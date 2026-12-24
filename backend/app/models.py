import uuid
from datetime import UTC, datetime
from typing import Any

from sqlalchemy import BigInteger, Boolean, CheckConstraint, DateTime, Float, ForeignKey, Index, Integer, String
from sqlalchemy.dialects.postgresql import JSONB, UUID
from sqlalchemy.orm import DeclarativeBase, Mapped, mapped_column


def utc_now() -> datetime:
    return datetime.now(UTC)


class Base(DeclarativeBase):
    type_annotation_map = {datetime: DateTime(timezone=True), uuid.UUID: UUID(as_uuid=True)}


class User(Base):
    __tablename__ = "users"

    id: Mapped[uuid.UUID] = mapped_column(primary_key=True, default=uuid.uuid4)
    # È l'email. Gli utenti nati prima delle email hanno ancora un nome, finché non la impostano.
    username: Mapped[str] = mapped_column(String(254), unique=True)
    password_hash: Mapped[str] = mapped_column(String(200))
    is_admin: Mapped[bool] = mapped_column(Boolean, default=False)
    created_at: Mapped[datetime] = mapped_column(default=utc_now)
    disabled_at: Mapped[datetime | None]


class Device(Base):
    """Telefono o browser collegato da un utente."""

    __tablename__ = "devices"

    id: Mapped[uuid.UUID] = mapped_column(primary_key=True, default=uuid.uuid4)
    user_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id"), index=True)
    name: Mapped[str] = mapped_column(String(80))
    created_at: Mapped[datetime] = mapped_column(default=utc_now)
    last_seen_at: Mapped[datetime | None]
    revoked_at: Mapped[datetime | None]


class RefreshToken(Base):
    __tablename__ = "refresh_tokens"

    id: Mapped[uuid.UUID] = mapped_column(primary_key=True, default=uuid.uuid4)
    device_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("devices.id", ondelete="CASCADE"), index=True)
    parent_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey("refresh_tokens.id", ondelete="SET NULL"))
    token_hash: Mapped[str] = mapped_column(String(64), unique=True)
    expires_at: Mapped[datetime]
    used_at: Mapped[datetime | None]
    confirmed_at: Mapped[datetime | None]
    replaced_at: Mapped[datetime | None]
    created_at: Mapped[datetime] = mapped_column(default=utc_now)


class Trip(Base):
    __tablename__ = "trips"

    id: Mapped[uuid.UUID] = mapped_column(primary_key=True)
    user_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id"), index=True)
    device_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("devices.id"), index=True)
    started_at: Mapped[datetime] = mapped_column(index=True)
    ended_at: Mapped[datetime | None]


class Sample(Base):
    __tablename__ = "samples"
    __table_args__ = (Index("ix_samples_ts_brin", "ts", postgresql_using="brin"),)

    trip_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("trips.id", ondelete="CASCADE"), primary_key=True)
    seq: Mapped[int] = mapped_column(Integer, primary_key=True)
    ts: Mapped[datetime]
    lat: Mapped[float | None] = mapped_column(Float)
    lon: Mapped[float | None] = mapped_column(Float)
    accuracy_m: Mapped[float | None] = mapped_column(Float)
    altitude_m: Mapped[float | None] = mapped_column(Float)
    gps_speed_kmh: Mapped[float | None] = mapped_column(Float)
    obd_speed_kmh: Mapped[float | None] = mapped_column(Float)
    rpm: Mapped[float | None] = mapped_column(Float)
    coolant_c: Mapped[float | None] = mapped_column(Float)
    load_pct: Mapped[float | None] = mapped_column(Float)
    maf_gs: Mapped[float | None] = mapped_column(Float)
    map_kpa: Mapped[float | None] = mapped_column(Float)
    fuel_lph: Mapped[float | None] = mapped_column(Float)
    voltage_v: Mapped[float | None] = mapped_column(Float)


class TripStats(Base):
    __tablename__ = "trip_stats"

    trip_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("trips.id", ondelete="CASCADE"), primary_key=True)
    distance_km: Mapped[float] = mapped_column(Float)
    duration_s: Mapped[int] = mapped_column(Integer)
    average_kmh: Mapped[float] = mapped_column(Float)
    max_kmh: Mapped[float] = mapped_column(Float)
    idle_pct: Mapped[float] = mapped_column(Float)
    fuel_l: Mapped[float | None] = mapped_column(Float)
    fuel_estimated: Mapped[bool] = mapped_column(Boolean, default=False)
    computed_at: Mapped[datetime] = mapped_column(default=utc_now)


class DtcEvent(Base):
    __tablename__ = "dtc_events"
    __table_args__ = (CheckConstraint("state IN ('stored', 'pending', 'permanent')", name="dtc_state"),)

    id: Mapped[uuid.UUID] = mapped_column(primary_key=True)
    user_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id"), index=True)
    code: Mapped[str] = mapped_column(String(5), index=True)
    state: Mapped[str] = mapped_column(String(10))
    observed_at: Mapped[datetime] = mapped_column(index=True)
    trip_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey("trips.id", ondelete="SET NULL"))


class FuelLog(Base):
    __tablename__ = "fuel_logs"

    id: Mapped[uuid.UUID] = mapped_column(primary_key=True)
    user_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id"), index=True)
    filled_at: Mapped[datetime] = mapped_column(index=True)
    liters: Mapped[float | None] = mapped_column(Float)
    price_eur_l: Mapped[float | None] = mapped_column(Float)
    total_eur: Mapped[float | None] = mapped_column(Float)
    odometer_km: Mapped[int | None] = mapped_column(Integer)
    full_tank: Mapped[bool] = mapped_column(Boolean, default=True)


class DiagnosticScan(Base):
    """Scansione delle centraline fatta dal telefono: l'elenco arriva già validato dallo schema."""

    __tablename__ = "diagnostic_scans"

    id: Mapped[uuid.UUID] = mapped_column(primary_key=True)
    user_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id"), index=True)
    device_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("devices.id"), index=True)
    started_at: Mapped[datetime] = mapped_column(index=True)
    finished_at: Mapped[datetime]
    voltage_v: Mapped[float | None] = mapped_column(Float)
    ecus: Mapped[list[dict[str, Any]]] = mapped_column(JSONB)


class ClearEvent(Base):
    """Tentativo di cancellazione degli errori di una centralina, riuscito o no."""

    __tablename__ = "clear_events"

    id: Mapped[uuid.UUID] = mapped_column(primary_key=True)
    user_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id"), index=True)
    device_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("devices.id"), index=True)
    at: Mapped[datetime] = mapped_column(index=True)
    ecu_address: Mapped[int] = mapped_column(Integer)
    ecu_name: Mapped[str] = mapped_column(String(80))
    protocol: Mapped[str | None] = mapped_column(String(3))
    success: Mapped[bool] = mapped_column(Boolean)
    message: Mapped[str] = mapped_column(String(200))
    before: Mapped[list[dict[str, Any]]] = mapped_column(JSONB)
    after: Mapped[list[dict[str, Any]] | None] = mapped_column(JSONB)


class Exploration(Base):
    """Esplorazione dei dati raggiungibili via OBD, rapida o completa su una centralina."""

    __tablename__ = "explorations"

    id: Mapped[uuid.UUID] = mapped_column(primary_key=True)
    user_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id"), index=True)
    device_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("devices.id"), index=True)
    kind: Mapped[str] = mapped_column(String(10))
    ecu_address: Mapped[int | None] = mapped_column(Integer)
    started_at: Mapped[datetime] = mapped_column(index=True)
    finished_at: Mapped[datetime | None]
    next_identifier: Mapped[int | None] = mapped_column(Integer)
    voltage_v: Mapped[float | None] = mapped_column(Float)
    message: Mapped[str | None] = mapped_column(String(200))


class ExplorationEntry(Base):
    __tablename__ = "exploration_entries"

    exploration_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("explorations.id", ondelete="CASCADE"), primary_key=True
    )
    ecu_address: Mapped[int] = mapped_column(Integer, primary_key=True)
    service: Mapped[int] = mapped_column(Integer, primary_key=True)
    identifier: Mapped[int] = mapped_column(Integer, primary_key=True)
    name: Mapped[str] = mapped_column(String(100))
    raw: Mapped[str] = mapped_column(String(1024))
    decoded: Mapped[str | None] = mapped_column(String(300))


class AuditLog(Base):
    __tablename__ = "audit_log"

    id: Mapped[int] = mapped_column(BigInteger, primary_key=True, autoincrement=True)
    at: Mapped[datetime] = mapped_column(default=utc_now, index=True)
    action: Mapped[str] = mapped_column(String(50))
    device_id: Mapped[uuid.UUID | None]
    user_id: Mapped[uuid.UUID | None]


def audit(action: str, device: Device | None = None, user_id: uuid.UUID | None = None) -> AuditLog:
    """Voce del registro: `user_id` indica l'utente coinvolto, se diverso da quello del dispositivo."""
    return AuditLog(
        action=action,
        device_id=device.id if device else None,
        user_id=user_id or (device.user_id if device else None),
    )
