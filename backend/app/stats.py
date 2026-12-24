from dataclasses import dataclass
from datetime import datetime
from typing import Protocol

MAX_SAMPLE_GAP_SECONDS = 10.0
IDLE_SPEED_KMH = 1.0
DIESEL_AIR_FUEL_RATIO = 22.0
DIESEL_GRAMS_PER_LITER = 832.0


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
