import uuid
from typing import Annotated, Any

from fastapi import APIRouter, HTTPException, Query, status
from pydantic import AwareDatetime
from sqlalchemy import delete, select
from sqlalchemy.dialects.postgresql import insert

from app.deps import CurrentDevice, Session
from app.models import AuditLog, ClearEvent, DiagnosticScan, DtcEvent, Exploration, ExplorationEntry, FuelLog, Sample, Trip, TripStats
from app.schemas import (
    ClearEventOut,
    DeleteDataRequest,
    DiagnosticScanOut,
    ExplorationIn,
    DtcEventIn,
    DtcEventOut,
    FuelLogIn,
    FuelLogOut,
    StatsOut,
    StatsSummary,
)
from app.stats import real_liters_per_100km

router = APIRouter(prefix="/v1", tags=["records"])


@router.post("/dtc-events", response_model=DtcEventOut)
async def add_dtc_event(body: DtcEventIn, device: CurrentDevice, session: Session) -> DtcEvent:
    if body.trip_id is not None and await session.get(Trip, body.trip_id) is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Viaggio non trovato")
    await session.execute(insert(DtcEvent).values(**body.model_dump()).on_conflict_do_nothing())
    await session.commit()
    return await session.get_one(DtcEvent, body.id)


@router.get("/dtc-events", response_model=list[DtcEventOut])
async def list_dtc_events(
    device: CurrentDevice,
    session: Session,
    limit: Annotated[int, Query(ge=1, le=500)] = 100,
) -> list[DtcEvent]:
    query = select(DtcEvent).order_by(DtcEvent.observed_at.desc()).limit(limit)
    return list((await session.execute(query)).scalars())


@router.post("/fuel-logs", response_model=FuelLogOut)
async def upsert_fuel_log(body: FuelLogIn, device: CurrentDevice, session: Session) -> FuelLog:
    values = body.model_dump()
    await session.execute(
        insert(FuelLog).values(**values).on_conflict_do_update(index_elements=[FuelLog.id], set_=values)
    )
    await session.commit()
    return await session.get_one(FuelLog, body.id, populate_existing=True)


@router.get("/fuel-logs", response_model=list[FuelLogOut])
async def list_fuel_logs(
    device: CurrentDevice,
    session: Session,
    limit: Annotated[int, Query(ge=1, le=500)] = 100,
) -> list[FuelLog]:
    query = select(FuelLog).order_by(FuelLog.odometer_km.desc()).limit(limit)
    return list((await session.execute(query)).scalars())


@router.delete("/fuel-logs/{log_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_fuel_log(log_id: uuid.UUID, device: CurrentDevice, session: Session) -> None:
    result = await session.execute(delete(FuelLog).where(FuelLog.id == log_id))
    await session.commit()
    if result.rowcount == 0:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Rifornimento non trovato")


@router.get("/stats", response_model=StatsSummary)
async def get_stats(
    device: CurrentDevice,
    session: Session,
    start: Annotated[AwareDatetime, Query(alias="from")],
    end: Annotated[AwareDatetime, Query(alias="to")],
) -> StatsSummary:
    if end <= start:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_ENTITY, "Intervallo non valido")
    rows = (
        await session.execute(
            select(TripStats)
            .join(Trip, Trip.id == TripStats.trip_id)
            .where(Trip.started_at >= start, Trip.started_at < end)
        )
    ).scalars().all()
    logs = (
        await session.execute(select(FuelLog).where(FuelLog.filled_at >= start, FuelLog.filled_at < end))
    ).scalars().all()

    distance = sum(row.distance_km for row in rows)
    duration = sum(row.duration_s for row in rows)
    moving_hours = sum(
        row.distance_km / row.average_kmh for row in rows if row.average_kmh > 0
    )
    fuel_rows = [row for row in rows if row.fuel_l is not None]
    fuel = sum(row.fuel_l or 0 for row in fuel_rows) if fuel_rows else None
    fuel_distance = sum(row.distance_km for row in fuel_rows)
    trip_rate = round(fuel / fuel_distance * 100, 2) if fuel and fuel_distance else None
    real_rate = real_liters_per_100km(list(logs))
    factor = round(real_rate / trip_rate, 3) if real_rate and trip_rate else None
    return StatsSummary(
        trips=len(rows),
        distance_km=round(distance, 2),
        duration_s=duration,
        average_kmh=round(distance / moving_hours, 1) if moving_hours else 0.0,
        max_kmh=max((row.max_kmh for row in rows), default=0.0),
        idle_pct=round(sum(row.idle_pct * row.duration_s for row in rows) / duration, 1) if duration else 0.0,
        trip_fuel_l=round(fuel, 2) if fuel is not None else None,
        trip_fuel_estimated=any(row.fuel_estimated for row in rows),
        trip_liters_per_100km=trip_rate,
        real_liters_per_100km=real_rate,
        calibration_factor=factor,
    )


@router.get("/export")
async def export_data(device: CurrentDevice, session: Session) -> dict[str, Any]:
    columns = Sample.__table__.columns.keys()
    trips = (await session.execute(select(Trip).order_by(Trip.started_at))).scalars().all()
    stats = {row.trip_id: row for row in (await session.execute(select(TripStats))).scalars()}
    samples = (await session.execute(select(Sample).order_by(Sample.trip_id, Sample.seq))).scalars().all()
    dtc = (await session.execute(select(DtcEvent).order_by(DtcEvent.observed_at))).scalars().all()
    fuel = (await session.execute(select(FuelLog).order_by(FuelLog.filled_at))).scalars().all()
    scans = (await session.execute(select(DiagnosticScan).order_by(DiagnosticScan.started_at))).scalars().all()
    clears = (await session.execute(select(ClearEvent).order_by(ClearEvent.at))).scalars().all()
    explorations = (await session.execute(select(Exploration).order_by(Exploration.started_at))).scalars().all()
    entry_columns = ExplorationEntry.__table__.columns.keys()
    entries = (await session.execute(select(ExplorationEntry))).scalars().all()
    session.add(AuditLog(action="data_exported", device_id=device.id))
    await session.commit()
    return {
        "trips": [
            {
                "id": trip.id,
                "started_at": trip.started_at,
                "ended_at": trip.ended_at,
                "stats": StatsOut.model_validate(stats[trip.id]) if trip.id in stats else None,
            }
            for trip in trips
        ],
        "samples": [{name: getattr(sample, name) for name in columns} for sample in samples],
        "dtc_events": [DtcEventOut.model_validate(row) for row in dtc],
        "fuel_logs": [FuelLogOut.model_validate(row) for row in fuel],
        "diagnostic_scans": [DiagnosticScanOut.model_validate(row) for row in scans],
        "clear_events": [ClearEventOut.model_validate(row) for row in clears],
        "explorations": [
            {"id": row.id, **ExplorationIn.model_validate(row, from_attributes=True).model_dump()}
            for row in explorations
        ],
        "exploration_entries": [{name: getattr(row, name) for name in entry_columns} for row in entries],
    }


@router.delete("/data", status_code=status.HTTP_204_NO_CONTENT)
async def delete_all_data(body: DeleteDataRequest, device: CurrentDevice, session: Session) -> None:
    for model in (DtcEvent, FuelLog, Trip, DiagnosticScan, ClearEvent, Exploration):
        await session.execute(delete(model))
    session.add(AuditLog(action="data_deleted", device_id=device.id))
    await session.commit()
