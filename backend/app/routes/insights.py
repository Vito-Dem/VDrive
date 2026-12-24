import uuid
from datetime import datetime
from typing import Annotated, Literal

from fastapi import APIRouter, HTTPException, Query, status
from pydantic import AwareDatetime
from sqlalchemy import ColumnElement, Float, cast, func, select, text
from sqlalchemy.dialects.postgresql import ARRAY

from app.deps import CurrentDevice, Session
from app.models import FuelLog, Sample, Trip, TripStats
from app.schemas import (
    ConsumptionOut,
    DistributionBand,
    DistributionOut,
    DrivingSlot,
    SeriesPoint,
    StretchOut,
)
from app.stats import refuel_stretches

router = APIRouter(prefix="/v1/stats", tags=["stats"])

# Limiti inferiori delle fasce: width_bucket restituisce 0 sotto il primo valore.
SPEED_BANDS = [1, 30, 50, 70, 90, 110, 130]
RPM_BANDS = [1, 1000, 1500, 2000, 2500, 3000, 3500]

From = Annotated[AwareDatetime, Query(alias="from")]
To = Annotated[AwareDatetime, Query(alias="to")]
TimeZone = Annotated[str, Query(alias="tz", min_length=1, max_length=64)]


_known_timezones: set[str] = set()


async def _check_period(session: Session, start: datetime, end: datetime, tz: str) -> None:
    if end <= start:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_ENTITY, "Intervallo non valido")
    if tz in _known_timezones:
        return
    # pg_timezone_names legge tutto il database dei fusi: lo si interroga una volta per nome.
    known = await session.execute(text("SELECT 1 FROM pg_timezone_names WHERE name = :tz"), {"tz": tz})
    if known.first() is None:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_ENTITY, "Fuso orario non valido")
    _known_timezones.add(tz)


def _band_labels(limits: list[int], unit: str, zero: str) -> list[str]:
    middle = [f"{low}–{high} {unit}" for low, high in zip(limits[1:], limits[2:])]
    return [zero, f"< {limits[1]} {unit}", *middle, f"≥ {limits[-1]} {unit}"]


@router.get("/series", response_model=list[SeriesPoint])
async def stats_series(
    device: CurrentDevice,
    session: Session,
    start: From,
    end: To,
    bucket: Literal["day", "week", "month"] = "day",
    tz: TimeZone = "Europe/Rome",
) -> list[SeriesPoint]:
    await _check_period(session, start, end, tz)
    # GROUP BY 1: con i parametri ripetuti PostgreSQL non riconosce l'espressione come uguale.
    rows = await session.execute(
        text(
            """
            SELECT date_trunc(:bucket, timezone(:tz, t.started_at))::date AS period,
                   count(*) AS trips,
                   sum(s.distance_km) AS distance_km,
                   sum(s.duration_s) AS duration_s,
                   max(s.max_kmh) AS max_kmh,
                   sum(CASE WHEN s.average_kmh > 0 THEN s.distance_km / s.average_kmh ELSE 0 END) AS moving_h,
                   sum(s.fuel_l) AS fuel_l,
                   sum(CASE WHEN s.fuel_l IS NOT NULL THEN s.distance_km ELSE 0 END) AS fuel_km
            FROM trips t JOIN trip_stats s ON s.trip_id = t.id
            WHERE t.user_id = :user_id AND t.started_at >= :start AND t.started_at < :end
            GROUP BY 1
            ORDER BY 1
            """
        ),
        {"user_id": device.user_id, "bucket": bucket, "tz": tz, "start": start, "end": end},
    )
    return [
        SeriesPoint(
            period=row.period,
            trips=row.trips,
            distance_km=round(row.distance_km, 2),
            duration_s=int(row.duration_s),
            max_kmh=row.max_kmh,
            average_kmh=round(row.distance_km / row.moving_h, 1) if row.moving_h else 0.0,
            fuel_l=round(row.fuel_l, 2) if row.fuel_l is not None else None,
            liters_per_100km=round(row.fuel_l / row.fuel_km * 100, 2) if row.fuel_l and row.fuel_km else None,
        )
        for row in rows
    ]


@router.get("/consumption", response_model=ConsumptionOut)
async def stats_consumption(device: CurrentDevice, session: Session) -> ConsumptionOut:
    """Litri messi e litri stimati tra un pieno e l'altro, su tutti i dati dell'utente."""
    logs = (await session.execute(select(FuelLog).where(FuelLog.user_id == device.user_id))).scalars().all()
    trips = (
        await session.execute(
            select(Trip.started_at, TripStats.distance_km, TripStats.fuel_l)
            .join(TripStats, TripStats.trip_id == Trip.id)
            .where(Trip.user_id == device.user_id)
        )
    ).all()
    stretches = refuel_stretches(list(logs), list(trips))
    usable = [item for item in stretches if item.issue is None]
    distance = sum(item.distance_km for item in usable)
    liters = sum(item.liters or 0 for item in usable)
    estimated = sum(item.estimated_l or 0 for item in usable)
    return ConsumptionOut(
        stretches=[StretchOut.model_validate(item) for item in stretches],
        real_liters_per_100km=round(liters / distance * 100, 2) if distance else None,
        trip_liters_per_100km=round(estimated / distance * 100, 2) if distance else None,
        calibration_factor=round(liters / estimated, 3) if estimated else None,
    )


async def _bands(
    session: Session, user_id: uuid.UUID, column: ColumnElement[float], limits: list[int], start: datetime, end: datetime
) -> list[int]:
    counts = [0] * (len(limits) + 1)
    band = func.width_bucket(column, cast(limits, ARRAY(Float))).label("band")
    query = (
        select(band, func.count().label("samples"))
        .select_from(Sample)
        .join(Trip, Trip.id == Sample.trip_id)
        .where(Trip.user_id == user_id, Trip.started_at >= start, Trip.started_at < end, column.is_not(None))
        .group_by(text("1"))
    )
    for row in await session.execute(query):
        counts[row.band] = row.samples
    return counts


@router.get("/distribution", response_model=DistributionOut)
async def stats_distribution(
    device: CurrentDevice,
    session: Session,
    start: From,
    end: To,
    tz: TimeZone = "Europe/Rome",
) -> DistributionOut:
    await _check_period(session, start, end, tz)
    params = {"user_id": device.user_id, "start": start, "end": end}
    speed_column = func.coalesce(Sample.obd_speed_kmh, Sample.gps_speed_kmh)
    speed = await _bands(session, device.user_id, speed_column, SPEED_BANDS, start, end)
    rpm = await _bands(session, device.user_id, Sample.rpm, RPM_BANDS, start, end)
    slots = await session.execute(
        text(
            """
            SELECT extract(isodow FROM timezone(:tz, t.started_at))::int AS weekday,
                   extract(hour FROM timezone(:tz, t.started_at))::int AS hour,
                   count(*) AS trips,
                   coalesce(sum(s.distance_km), 0) AS distance_km
            FROM trips t LEFT JOIN trip_stats s ON s.trip_id = t.id
            WHERE t.user_id = :user_id AND t.started_at >= :start AND t.started_at < :end
            GROUP BY 1, 2
            """
        ),
        {**params, "tz": tz},
    )
    return DistributionOut(
        speed=[
            DistributionBand(label=label, samples=count)
            for label, count in zip(_band_labels(SPEED_BANDS, "km/h", "Fermo"), speed)
        ],
        rpm=[
            DistributionBand(label=label, samples=count)
            for label, count in zip(_band_labels(RPM_BANDS, "giri", "Motore spento"), rpm)
        ],
        slots=[
            DrivingSlot(weekday=row.weekday, hour=row.hour, trips=row.trips, distance_km=round(row.distance_km, 2))
            for row in slots
        ],
    )
