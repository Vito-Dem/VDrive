from dataclasses import dataclass
from datetime import UTC, datetime, timedelta

from app.stats import compute_trip_stats, real_liters_per_100km, refuel_stretches

START = datetime(2026, 1, 1, tzinfo=UTC)


@dataclass
class Point:
    seconds: int
    obd_speed_kmh: float | None = 0
    gps_speed_kmh: float | None = None
    rpm: float | None = 800
    maf_gs: float | None = None
    fuel_lph: float | None = None

    @property
    def ts(self) -> datetime:
        return START + timedelta(seconds=self.seconds)


@dataclass
class Fill:
    day: int
    odometer_km: int | None
    liters: float | None
    full_tank: bool = True
    total_eur: float | None = None

    @property
    def filled_at(self) -> datetime:
        return START + timedelta(days=self.day)


def test_empty_trip() -> None:
    assert compute_trip_stats([]).distance_km == 0


def test_large_gaps_do_not_invent_distance() -> None:
    stats = compute_trip_stats([Point(0, 100), Point(3_600, 100)])
    assert stats.distance_km == 0
    assert stats.duration_s == 3_600


def test_gps_is_used_when_obd_speed_is_missing() -> None:
    stats = compute_trip_stats([Point(0, None, 36), Point(10, None, 36)])
    assert stats.distance_km == 0.1


def test_idle_percentage() -> None:
    stats = compute_trip_stats([Point(0), Point(5), Point(10, 30), Point(15, 30)])
    assert stats.idle_pct == 66.7


def test_maf_fuel_is_marked_as_estimated() -> None:
    stats = compute_trip_stats([Point(0, maf_gs=20), Point(10, maf_gs=20)])
    assert stats.fuel_estimated is True
    assert stats.fuel_l is not None


def test_engine_off_burns_no_fuel_even_with_a_bogus_maf() -> None:
    # Start&Stop: 10 s di motore acceso a 20 g/s, poi 10 s spento con il debimetro a 178,9 g/s.
    points = [Point(0, maf_gs=20), Point(10, rpm=0, maf_gs=178.9), Point(20, rpm=0, maf_gs=178.9)]
    stats = compute_trip_stats(points)
    assert stats.fuel_l == compute_trip_stats(points[:2]).fuel_l
    assert stats.fuel_estimated is True


def test_engine_off_alone_is_not_fuel_data() -> None:
    stats = compute_trip_stats([Point(0, rpm=0, maf_gs=178.9), Point(10, rpm=0, maf_gs=178.9)])
    assert stats.fuel_l is None


def test_maf_without_rpm_is_still_estimated() -> None:
    stats = compute_trip_stats([Point(0, rpm=None, maf_gs=20), Point(10, rpm=None, maf_gs=20)])
    assert stats.fuel_l is not None and stats.fuel_l > 0


def test_real_consumption_ignores_first_fill() -> None:
    logs = [Fill(0, 1_000, 50), Fill(1, 1_400, 10, full_tank=False), Fill(2, 2_000, 40)]
    assert real_liters_per_100km(logs) == 5.0


def test_real_consumption_needs_two_full_tanks() -> None:
    assert real_liters_per_100km([Fill(0, 1_000, 50), Fill(1, 1_500, 20, full_tank=False)]) is None


def test_real_consumption_counts_fills_without_odometer() -> None:
    assert real_liters_per_100km([Fill(0, 1_000, 50), Fill(1, None, 10), Fill(2, 2_000, 40)]) == 5.0
    assert real_liters_per_100km([Fill(0, None, 50), Fill(1, None, 40)]) is None


def test_real_consumption_skips_stretches_with_unknown_liters() -> None:
    logs = [Fill(0, 1_000, 50), Fill(1, None, None), Fill(2, 2_000, 40), Fill(3, 2_500, 30)]
    assert real_liters_per_100km(logs) == 6.0
    assert real_liters_per_100km(logs[:3]) is None


@dataclass
class Drive:
    day: float
    distance_km: float
    fuel_l: float | None

    @property
    def started_at(self) -> datetime:
        return START + timedelta(days=self.day)


def test_stretch_compares_added_and_estimated_liters() -> None:
    logs = [Fill(0, None, 50, total_eur=99), Fill(5, None, 10, False, 20), Fill(10, None, 20, total_eur=40)]
    drives = [Drive(0.5, 200, 16), Drive(6, 300, 24), Drive(11, 100, 8)]
    [stretch] = refuel_stretches(logs, drives)
    assert (stretch.trips, stretch.distance_km, stretch.liters, stretch.estimated_l) == (2, 500, 30, 40)
    assert stretch.total_eur == 60
    assert stretch.issue is None


def test_stretch_with_missing_data_is_not_comparable() -> None:
    drives = [Drive(0.5, 500, 40)]

    def issue(logs: list[Fill], trips: list[Drive]) -> str | None:
        [stretch] = refuel_stretches(logs, trips)
        return stretch.issue

    assert issue([Fill(0, None, 50), Fill(5, None, None, False), Fill(10, None, 20)], drives) == "liters"
    # L'app ha iniziato a registrare a metà del tratto.
    assert issue([Fill(0, None, 50), Fill(10, None, 30)], [Drive(5, 300, 24)]) == "trips"
    assert issue([Fill(0, None, 50), Fill(10, None, 30)], []) == "trips"
    assert issue([Fill(0, 1_000, 50), Fill(10, 1_800, 30)], drives) == "trips"
    assert issue([Fill(0, 1_000, 50), Fill(10, 1_510, 30)], drives) is None
    assert issue([Fill(0, None, 50), Fill(10, None, 30)], [*drives, Drive(3, 200, None)]) == "estimate"


def test_stretches_need_two_full_tanks() -> None:
    assert refuel_stretches([Fill(0, None, 50), Fill(5, None, 20, False)], [Drive(1, 100, 8)]) == []
