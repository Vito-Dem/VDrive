import asyncio
import uuid
from typing import Annotated, Any, TypeVar

from fastapi import APIRouter, HTTPException, Query, Request, status
from pydantic import AwareDatetime
from sqlalchemy import Select, delete, select, update
from sqlalchemy.dialects.postgresql import insert

from app.deps import CurrentDevice, EditingDevice, Session, get_owned
from app.models import (
    ClearEvent,
    DiagnosticScan,
    DtcEvent,
    Exploration,
    ExplorationEntry,
    FuelLog,
    Sample,
    Trip,
    TripStats,
    audit,
)
from app.receipts import ReceiptError, read_receipt
from app.schemas import (
    ClearEventOut,
    DeleteDataRequest,
    DiagnosticScanOut,
    ExplorationIn,
    DtcEventIn,
    DtcEventOut,
    FuelLogIn,
    FuelLogOut,
    FuelLogValues,
    FuelReceiptOut,
    StatsOut,
    StatsSummary,
)
from app.stats import real_liters_per_100km

router = APIRouter(prefix="/v1", tags=["records"])
T = TypeVar("T")


@router.post("/dtc-events", response_model=DtcEventOut)
async def add_dtc_event(body: DtcEventIn, device: CurrentDevice, session: Session) -> DtcEvent:
    if body.trip_id is not None:
        await get_owned(session, device, Trip, body.trip_id, "Viaggio non trovato")
    await session.execute(
        insert(DtcEvent).values(user_id=device.user_id, **body.model_dump()).on_conflict_do_nothing()
    )
    await session.commit()
    return await get_owned(session, device, DtcEvent, body.id, "Errore non trovato")


@router.get("/dtc-events", response_model=list[DtcEventOut])
async def list_dtc_events(
    device: CurrentDevice,
    session: Session,
    limit: Annotated[int, Query(ge=1, le=500)] = 100,
) -> list[DtcEvent]:
    query = (
        select(DtcEvent)
        .where(DtcEvent.user_id == device.user_id)
        .order_by(DtcEvent.observed_at.desc())
        .limit(limit)
    )
    return list((await session.execute(query)).scalars())


@router.post("/fuel-logs", response_model=FuelLogOut)
async def add_fuel_log(body: FuelLogIn, device: EditingDevice, session: Session) -> FuelLog:
    # Se il telefono ripete un invio già riuscito, non deve cancellare i dettagli aggiunti dal sito.
    await session.execute(
        insert(FuelLog).values(user_id=device.user_id, **body.model_dump()).on_conflict_do_nothing()
    )
    await session.commit()
    return await get_owned(session, device, FuelLog, body.id, "Rifornimento non trovato")


@router.post("/fuel-logs/receipt", response_model=FuelReceiptOut)
async def read_fuel_receipt(request: Request, _: EditingDevice) -> FuelReceiptOut:
    """Legge la ricevuta PDF inviata come corpo della richiesta, senza salvare nulla."""
    content = await request.body()
    try:
        return await asyncio.to_thread(read_receipt, content)
    except ReceiptError as error:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_ENTITY, str(error)) from error


@router.put("/fuel-logs/{log_id}", response_model=FuelLogOut)
async def update_fuel_log(
    log_id: uuid.UUID, body: FuelLogValues, device: EditingDevice, session: Session
) -> FuelLog:
    await session.execute(
        update(FuelLog).where(FuelLog.id == log_id, FuelLog.user_id == device.user_id).values(**body.model_dump())
    )
    await session.commit()
    return await get_owned(session, device, FuelLog, log_id, "Rifornimento non trovato")


@router.get("/fuel-logs", response_model=list[FuelLogOut])
async def list_fuel_logs(
    device: CurrentDevice,
    session: Session,
    limit: Annotated[int, Query(ge=1, le=500)] = 100,
) -> list[FuelLog]:
    query = (
        select(FuelLog)
        .where(FuelLog.user_id == device.user_id)
        .order_by(FuelLog.filled_at.desc())
        .limit(limit)
    )
    return list((await session.execute(query)).scalars())


@router.delete("/fuel-logs/{log_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_fuel_log(log_id: uuid.UUID, device: EditingDevice, session: Session) -> None:
    result = await session.execute(delete(FuelLog).where(FuelLog.id == log_id, FuelLog.user_id == device.user_id))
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
            .where(Trip.user_id == device.user_id, Trip.started_at >= start, Trip.started_at < end)
        )
    ).scalars().all()
    logs = (
        await session.execute(
            select(FuelLog).where(
                FuelLog.user_id == device.user_id, FuelLog.filled_at >= start, FuelLog.filled_at < end
            )
        )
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
    entry_columns = ExplorationEntry.__table__.columns.keys()

    async def rows(query: Select[tuple[T]]) -> list[T]:
        return list((await session.execute(query)).scalars())

    def own(model: type[T], order: Any) -> Select[tuple[T]]:
        return select(model).where(model.user_id == device.user_id).order_by(order)

    own_trips = select(Trip.id).where(Trip.user_id == device.user_id)
    own_explorations = select(Exploration.id).where(Exploration.user_id == device.user_id)
    trips = await rows(own(Trip, Trip.started_at))
    stats = {row.trip_id: row for row in await rows(select(TripStats).where(TripStats.trip_id.in_(own_trips)))}
    samples = await rows(select(Sample).where(Sample.trip_id.in_(own_trips)).order_by(Sample.trip_id, Sample.seq))
    dtc = await rows(own(DtcEvent, DtcEvent.observed_at))
    fuel = await rows(own(FuelLog, FuelLog.filled_at))
    scans = await rows(own(DiagnosticScan, DiagnosticScan.started_at))
    clears = await rows(own(ClearEvent, ClearEvent.at))
    explorations = await rows(own(Exploration, Exploration.started_at))
    entries = await rows(select(ExplorationEntry).where(ExplorationEntry.exploration_id.in_(own_explorations)))
    session.add(audit("data_exported", device))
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
        await session.execute(delete(model).where(model.user_id == device.user_id))
    session.add(audit("data_deleted", device))
    await session.commit()
