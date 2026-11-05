"""Scansioni delle centraline e cancellazioni degli errori

Revision ID: 0002
Revises: 0001
"""
import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects.postgresql import JSONB, UUID

revision = "0002"
down_revision = "0001"
branch_labels = None
depends_on = None

_uuid = UUID(as_uuid=True)
_time = sa.DateTime(timezone=True)


def upgrade() -> None:
    op.create_table(
        "diagnostic_scans",
        sa.Column("id", _uuid, primary_key=True),
        sa.Column("device_id", _uuid, sa.ForeignKey("devices.id"), nullable=False),
        sa.Column("started_at", _time, nullable=False),
        sa.Column("finished_at", _time, nullable=False),
        sa.Column("voltage_v", sa.Float()),
        sa.Column("ecus", JSONB(), nullable=False),
    )
    op.create_index("ix_diagnostic_scans_device_id", "diagnostic_scans", ["device_id"])
    op.create_index("ix_diagnostic_scans_started_at", "diagnostic_scans", ["started_at"])
    op.create_table(
        "clear_events",
        sa.Column("id", _uuid, primary_key=True),
        sa.Column("device_id", _uuid, sa.ForeignKey("devices.id"), nullable=False),
        sa.Column("at", _time, nullable=False),
        sa.Column("ecu_address", sa.Integer(), nullable=False),
        sa.Column("ecu_name", sa.String(80), nullable=False),
        sa.Column("protocol", sa.String(3)),
        sa.Column("success", sa.Boolean(), nullable=False),
        sa.Column("message", sa.String(200), nullable=False),
        sa.Column("before", JSONB(), nullable=False),
        sa.Column("after", JSONB()),
    )
    op.create_index("ix_clear_events_device_id", "clear_events", ["device_id"])
    op.create_index("ix_clear_events_at", "clear_events", ["at"])


def downgrade() -> None:
    op.drop_table("clear_events")
    op.drop_table("diagnostic_scans")
