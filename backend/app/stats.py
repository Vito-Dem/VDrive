from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Literal, Protocol

MAX_SAMPLE_GAP_SECONDS = 10.0
IDLE_SPEED_KMH = 1.0
DIESEL_AIR_FUEL_RATIO = 22.0
DIESEL_GRAMS_PER_LITER = 832.0
# Quanto i chilometri dei viaggi possono scostarsi dal contachilometri, e quanti possono non avere
# il consumo, prima che un tratto non sia più confrontabile.
MAX_DISTANCE_MISMATCH = 0.1


class SampleLike(Protocol):
    ts: datetime
    obd_speed_kmh: float | None
    gps_speed_kmh: float | None
    rpm: float | None
    maf_gs: float | None
    fuel_lph: float | None


class FuelLogLike(Protocol):
    filled_at: datetime
    liters: float | None
    odometer_km: int | None
    full_tank: bool


class RefuelLike(FuelLogLike, Protocol):
    total_eur: float | None


class TripLike(Protocol):
    started_at: datetime
    distance_km: float
    fuel_l: float | None


@dataclass(frozen=True)
class Stretch:
    """Da un pieno al successivo: i litri messi alla fine sono quelli consumati nel tratto."""

    start: datetime
    end: datetime
    trips: int
    distance_km: float
    liters: float | None
    total_eur: float | None
    estimated_l: float | None
    # Perché i litri messi e quelli stimati non si possono confrontare.
    issue: Literal["liters", "trips", "estimate"] | None


@dataclass(frozen=True)
class ComputedStats:
    distance_km: float
    duration_s: int
    average_kmh: float
    max_kmh: float
    idle_pct: float
    fuel_l: float | None
    fuel_estimated: bool


def _speed(sample: SampleLike) -> float | None:
    return sample.obd_speed_kmh if sample.obd_speed_kmh is not None else sample.gps_speed_kmh


def _fuel_rate(sample: SampleLike) -> tuple[float | None, bool]:
    if sample.rpm is not None and sample.rpm <= 0:
        # Motore spento, per esempio con lo Start&Stop: sulla Giulietta il debimetro segna
        # valori senza senso (circa 179 g/s), ma il consumo è zero: l'intervallo non conta.
        return None, False
    if sample.fuel_lph is not None:
        return sample.fuel_lph, False
    if sample.maf_gs is not None:
        # Stima grezza: su un diesel il rapporto aria/gasolio varia molto.
        # I rifornimenti reali la correggono con il fattore di calibrazione.
        return sample.maf_gs * 3600 / (DIESEL_AIR_FUEL_RATIO * DIESEL_GRAMS_PER_LITER), True
    return None, False


def compute_trip_stats(samples: list[SampleLike]) -> ComputedStats:
    ordered = sorted(samples, key=lambda sample: sample.ts)
    distance_km = moving_seconds = idle_seconds = covered_seconds = fuel_l = 0.0
    has_fuel = estimated = False

    for current, following in zip(ordered, ordered[1:]):
        gap = (following.ts - current.ts).total_seconds()
        if gap <= 0 or gap > MAX_SAMPLE_GAP_SECONDS:
            continue
        covered_seconds += gap
        speed = _speed(current)
        if speed is not None:
            distance_km += speed * gap / 3600
            if speed > IDLE_SPEED_KMH:
                moving_seconds += gap
            elif (current.rpm or 0) > 0:
                idle_seconds += gap
        rate, is_estimate = _fuel_rate(current)
        if rate is not None:
            has_fuel = True
            estimated = estimated or is_estimate
            fuel_l += rate * gap / 3600

    speeds = [speed for sample in ordered if (speed := _speed(sample)) is not None]
    duration_s = int((ordered[-1].ts - ordered[0].ts).total_seconds()) if ordered else 0
    return ComputedStats(
        distance_km=round(distance_km, 3),
        duration_s=duration_s,
        average_kmh=round(distance_km / (moving_seconds / 3600), 1) if moving_seconds else 0.0,
        max_kmh=max(speeds, default=0.0),
        idle_pct=round(idle_seconds / covered_seconds * 100, 1) if covered_seconds else 0.0,
        fuel_l=round(fuel_l, 3) if has_fuel else None,
        fuel_estimated=estimated,
    )


def real_liters_per_100km(logs: list[FuelLogLike]) -> float | None:
    """Consumo reale tra i pieni con i chilometri: i litri del primo pieno non contano.

    Un tratto in cui mancano i litri di un rifornimento si scarta, altrimenti il consumo
    risulterebbe più basso del vero.
    """
    liters = distance = 0.0
    previous_km: int | None = None
    since_previous: float | None = None
    for log in sorted(logs, key=lambda log: log.filled_at):
        if since_previous is not None:
            since_previous = since_previous + log.liters if log.liters is not None else None
        if log.full_tank and log.odometer_km is not None:
            if previous_km is not None and since_previous is not None and log.odometer_km > previous_km:
                liters += since_previous
                distance += log.odometer_km - previous_km
            previous_km = log.odometer_km
            since_previous = 0.0
    return round(liters / distance * 100, 2) if distance else None


def _total(values: list[float | None]) -> float | None:
    """Somma, sconosciuta se manca anche un solo valore."""
    known = [value for value in values if value is not None]
    return sum(known) if len(known) == len(values) else None


def refuel_stretches(logs: list[RefuelLike], trips: list[TripLike]) -> list[Stretch]:
    """Confronta, tra un pieno e il successivo, i litri messi con quelli stimati dai viaggi."""
    ordered = sorted(logs, key=lambda log: log.filled_at)
    full = [index for index, log in enumerate(ordered) if log.full_tank]
    first_trip = min((trip.started_at for trip in trips), default=None)
    stretches = []
    for first, last in zip(full, full[1:]):
        start, end = ordered[first], ordered[last]
        refuels = ordered[first + 1 : last + 1]
        driven = [trip for trip in trips if start.filled_at <= trip.started_at < end.filled_at]
        distance = sum(trip.distance_km for trip in driven)
        measured = [trip for trip in driven if trip.fuel_l is not None]
        measured_km = sum(trip.distance_km for trip in measured)
        estimated = sum(trip.fuel_l or 0 for trip in measured) or None
        liters = _total([log.liters for log in refuels])

        odometer = None
        if start.odometer_km is not None and end.odometer_km is not None and end.odometer_km > start.odometer_km:
            odometer = end.odometer_km - start.odometer_km
        # Prima del primo viaggio l'app non registrava: quei chilometri mancano.
        recorded = first_trip is not None and first_trip <= start.filled_at + timedelta(days=1)
        if odometer is not None and abs(odometer - distance) > odometer * MAX_DISTANCE_MISMATCH:
            recorded = False

        issue: Literal["liters", "trips", "estimate"] | None = None
        if liters is None:
            issue = "liters"
        elif not recorded or not distance:
            issue = "trips"
        elif estimated is None or measured_km < distance * (1 - MAX_DISTANCE_MISMATCH):
            issue = "estimate"
        stretches.append(
            Stretch(
                start=start.filled_at,
                end=end.filled_at,
                trips=len(driven),
                distance_km=round(odometer if odometer is not None else distance, 2),
                liters=round(liters, 2) if liters is not None else None,
                total_eur=_total([log.total_eur for log in refuels]),
                estimated_l=round(estimated, 2) if estimated is not None else None,
                issue=issue,
            )
        )
    return stretches
