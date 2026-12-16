import uuid
from typing import Annotated, Any

from fastapi import APIRouter, HTTPException, Query, status
from pydantic import AwareDatetime
from sqlalchemy import select
from sqlalchemy.dialects.postgresql import insert

from app.deps import CurrentDevice, Session
from app.models import Device, Sample, Trip, TripStats, utc_now
from app.schemas import BatchResult, SampleBatch, SampleIn, StatsOut, TripCreate, TripFinish, TripOut, TripSamplePoint
from app.stats import compute_trip_stats

router = APIRouter(prefix="/v1/trips", tags=["trips"])
MAX_TRACK_POINTS = 5_000


def _trip_out(trip: Trip, stats: TripStats | None) -> TripOut:
    return TripOut(
        id=trip.id,
        started_at=trip.started_at,
        ended_at=trip.ended_at,
        stats=StatsOut.model_validate(stats) if stats else None,
    )


async def _get_trip(session: Session, device: Device, trip_id: uuid.UUID) -> Trip:
    trip = await session.get(Trip, trip_id)
    # Il viaggio di un altro utente non esiste: nessun indizio sugli identificativi altrui.
    if trip is None or trip.user_id != device.user_id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Viaggio non trovato")
    return trip


@router.post("", response_model=TripOut)
async def create_trip(body: TripCreate, device: CurrentDevice, session: Session) -> TripOut:
    await session.execute(
        insert(Trip)
        .values(id=body.id, user_id=device.user_id, device_id=device.id, started_at=body.started_at)
        .on_conflict_do_nothing(index_elements=[Trip.id])
    )
    await session.commit()
    trip = await _get_trip(session, device, body.id)
    return _trip_out(trip, await session.get(TripStats, trip.id))


@router.post("/{trip_id}/samples/batch", response_model=BatchResult)
async def add_samples(trip_id: uuid.UUID, body: SampleBatch, device: CurrentDevice, session: Session) -> BatchResult:
    await _get_trip(session, device, trip_id)
    values = [{"trip_id": trip_id, **sample.model_dump()} for sample in body.samples]
    result = await session.execute(
        insert(Sample).values(values).on_conflict_do_nothing().returning(Sample.seq)
    )
    stored = len(result.all())
    await session.commit()
    return BatchResult(received=len(body.samples), stored=stored)


@router.post("/{trip_id}/finish", response_model=TripOut)
async def finish_trip(trip_id: uuid.UUID, body: TripFinish, device: CurrentDevice, session: Session) -> TripOut:
    trip = await _get_trip(session, device, trip_id)
    samples = (await session.execute(select(Sample).where(Sample.trip_id == trip_id))).scalars().all()
    computed = compute_trip_stats(list(samples))
    trip.ended_at = body.ended_at
    values = {**computed.__dict__, "computed_at": utc_now()}
    await session.execute(
        insert(TripStats)
        .values(trip_id=trip_id, **values)
        .on_conflict_do_update(index_elements=[TripStats.trip_id], set_=values)
    )
    await session.commit()
    return _trip_out(trip, await session.get(TripStats, trip_id, populate_existing=True))


@router.get("", response_model=list[TripOut])
async def list_trips(
    device: CurrentDevice,
    session: Session,
    limit: Annotated[int, Query(ge=1, le=200)] = 50,
    before: AwareDatetime | None = None,
) -> list[TripOut]:
    query = (
        select(Trip, TripStats)
        .outerjoin(TripStats, TripStats.trip_id == Trip.id)
        .where(Trip.user_id == device.user_id)
        .order_by(Trip.started_at.desc())
        .limit(limit)
    )
    if before is not None:
        query = query.where(Trip.started_at < before)
    return [_trip_out(trip, stats) for trip, stats in (await session.execute(query)).all()]


@router.get("/{trip_id}", response_model=TripOut)
async def get_trip(trip_id: uuid.UUID, device: CurrentDevice, session: Session) -> TripOut:
    trip = await _get_trip(session, device, trip_id)
    return _trip_out(trip, await session.get(TripStats, trip_id))


@router.get("/{trip_id}/samples/raw", response_model=list[SampleIn])
async def get_raw_samples(
    trip_id: uuid.UUID,
    device: CurrentDevice,
    session: Session,
    after: Annotated[int, Query(ge=-1)] = -1,
    limit: Annotated[int, Query(ge=1, le=2_000)] = 2_000,
) -> list[SampleIn]:
    """Campioni completi, a pagine per numero progressivo: servono all'app per ripristinare i viaggi."""
    await _get_trip(session, device, trip_id)
    rows = (
        await session.execute(
            select(Sample).where(Sample.trip_id == trip_id, Sample.seq > after).order_by(Sample.seq).limit(limit)
        )
    ).scalars()
    fields = SampleIn.model_fields.keys()
    return [SampleIn.model_validate({name: getattr(row, name) for name in fields}) for row in rows]


@router.get("/{trip_id}/samples", response_model=list[TripSamplePoint])
async def get_trip_samples(
    trip_id: uuid.UUID,
    device: CurrentDevice,
    session: Session,
    points: Annotated[int, Query(ge=10, le=MAX_TRACK_POINTS)] = 600,
) -> list[TripSamplePoint]:
    """Serie temporali per i grafici: senza coordinate, ridotte a circa `points` valori."""
    await _get_trip(session, device, trip_id)
    rows = (
        await session.execute(
            select(
                Sample.ts,
                Sample.obd_speed_kmh,
                Sample.gps_speed_kmh,
                Sample.rpm,
                Sample.coolant_c,
                Sample.load_pct,
                Sample.voltage_v,
                Sample.fuel_lph,
                Sample.altitude_m,
            )
            .where(Sample.trip_id == trip_id)
            .order_by(Sample.seq)
        )
    ).all()
    step = -(-len(rows) // points) or 1
    return [
        TripSamplePoint(
            ts=row.ts,
            speed_kmh=row.obd_speed_kmh if row.obd_speed_kmh is not None else row.gps_speed_kmh,
            rpm=row.rpm,
            coolant_c=row.coolant_c,
            load_pct=row.load_pct,
            voltage_v=row.voltage_v,
            fuel_lph=row.fuel_lph,
            altitude_m=row.altitude_m,
        )
        for row in rows[::step]
    ]


@router.get("/{trip_id}/track")
async def get_track(trip_id: uuid.UUID, device: CurrentDevice, session: Session) -> dict[str, Any]:
    await _get_trip(session, device, trip_id)
    rows = (
        await session.execute(
            select(Sample.lon, Sample.lat, Sample.obd_speed_kmh, Sample.gps_speed_kmh)
            .where(Sample.trip_id == trip_id, Sample.lat.is_not(None), Sample.lon.is_not(None))
            .order_by(Sample.seq)
        )
    ).all()
    step = max(1, len(rows) // MAX_TRACK_POINTS + 1)
    points = rows[::step]
    return {
        "type": "Feature",
        "geometry": {"type": "LineString", "coordinates": [[row.lon, row.lat] for row in points]},
        "properties": {
            "speeds_kmh": [
                row.obd_speed_kmh if row.obd_speed_kmh is not None else row.gps_speed_kmh for row in points
            ],
        },
    }
