"""Schema iniziale

Revision ID: 0001
Revises:
"""
import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects.postgresql import UUID

revision = "0001"
down_revision = None
branch_labels = None
depends_on = None

_uuid = UUID(as_uuid=True)
_time = sa.DateTime(timezone=True)


def upgrade() -> None:
    op.create_table(
        "devices",
        sa.Column("id", _uuid, primary_key=True),
        sa.Column("name", sa.String(80), nullable=False),
        sa.Column("created_at", _time, nullable=False),
        sa.Column("last_seen_at", _time),
        sa.Column("revoked_at", _time),
    )
    op.create_table(
        "pairing_codes",
        sa.Column("id", _uuid, primary_key=True),
        sa.Column("code_hash", sa.String(64), nullable=False, unique=True),
        sa.Column("expires_at", _time, nullable=False),
        sa.Column("used_at", _time),
        sa.Column("created_at", _time, nullable=False),
    )
    op.create_table(
        "refresh_tokens",
        sa.Column("id", _uuid, primary_key=True),
        sa.Column("device_id", _uuid, sa.ForeignKey("devices.id", ondelete="CASCADE"), nullable=False),
        sa.Column("parent_id", _uuid, sa.ForeignKey("refresh_tokens.id", ondelete="SET NULL")),
        sa.Column("token_hash", sa.String(64), nullable=False, unique=True),
        sa.Column("expires_at", _time, nullable=False),
        sa.Column("used_at", _time),
        sa.Column("confirmed_at", _time),
        sa.Column("replaced_at", _time),
        sa.Column("created_at", _time, nullable=False),
    )
    op.create_index("ix_refresh_tokens_device_id", "refresh_tokens", ["device_id"])
    op.create_table(
        "trips",
        sa.Column("id", _uuid, primary_key=True),
        sa.Column("device_id", _uuid, sa.ForeignKey("devices.id"), nullable=False),
        sa.Column("started_at", _time, nullable=False),
        sa.Column("ended_at", _time),
    )
    op.create_index("ix_trips_device_id", "trips", ["device_id"])
    op.create_index("ix_trips_started_at", "trips", ["started_at"])
    op.create_table(
        "samples",
        sa.Column("trip_id", _uuid, sa.ForeignKey("trips.id", ondelete="CASCADE"), primary_key=True),
        sa.Column("seq", sa.Integer(), primary_key=True),
        sa.Column("ts", _time, nullable=False),
        *[
            sa.Column(name, sa.Float())
            for name in (
                "lat", "lon", "accuracy_m", "altitude_m", "gps_speed_kmh", "obd_speed_kmh", "rpm",
                "coolant_c", "load_pct", "maf_gs", "map_kpa", "fuel_lph", "voltage_v",
            )
        ],
    )
    op.create_index("ix_samples_ts_brin", "samples", ["ts"], postgresql_using="brin")
    op.create_table(
        "trip_stats",
        sa.Column("trip_id", _uuid, sa.ForeignKey("trips.id", ondelete="CASCADE"), primary_key=True),
        sa.Column("distance_km", sa.Float(), nullable=False),
        sa.Column("duration_s", sa.Integer(), nullable=False),
        sa.Column("average_kmh", sa.Float(), nullable=False),
        sa.Column("max_kmh", sa.Float(), nullable=False),
        sa.Column("idle_pct", sa.Float(), nullable=False),
        sa.Column("fuel_l", sa.Float()),
        sa.Column("fuel_estimated", sa.Boolean(), nullable=False),
        sa.Column("computed_at", _time, nullable=False),
    )
    op.create_table(
        "dtc_events",
        sa.Column("id", _uuid, primary_key=True),
        sa.Column("code", sa.String(5), nullable=False),
        sa.Column("state", sa.String(10), nullable=False),
        sa.Column("observed_at", _time, nullable=False),
        sa.Column("trip_id", _uuid, sa.ForeignKey("trips.id", ondelete="SET NULL")),
        sa.CheckConstraint("state IN ('stored', 'pending', 'permanent')", name="dtc_state"),
    )
    op.create_index("ix_dtc_events_code", "dtc_events", ["code"])
    op.create_index("ix_dtc_events_observed_at", "dtc_events", ["observed_at"])
    op.create_table(
        "fuel_logs",
        sa.Column("id", _uuid, primary_key=True),
        sa.Column("filled_at", _time, nullable=False),
        sa.Column("liters", sa.Float(), nullable=False),
        sa.Column("total_eur", sa.Float()),
        sa.Column("odometer_km", sa.Integer(), nullable=False),
        sa.Column("full_tank", sa.Boolean(), nullable=False),
    )
    op.create_index("ix_fuel_logs_filled_at", "fuel_logs", ["filled_at"])
    op.create_table(
        "audit_log",
        sa.Column("id", sa.BigInteger(), primary_key=True, autoincrement=True),
        sa.Column("at", _time, nullable=False),
        sa.Column("action", sa.String(50), nullable=False),
        sa.Column("device_id", _uuid),
    )
    op.create_index("ix_audit_log_at", "audit_log", ["at"])


def downgrade() -> None:
    for table in (
        "audit_log", "fuel_logs", "dtc_events", "trip_stats", "samples",
        "trips", "refresh_tokens", "pairing_codes", "devices",
    ):
        op.drop_table(table)
