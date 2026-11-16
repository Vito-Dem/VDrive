"""Esplorazioni dei dati raggiungibili via OBD

Revision ID: 0003
Revises: 0002
"""
import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects.postgresql import UUID

revision = "0003"
down_revision = "0002"
branch_labels = None
depends_on = None

_uuid = UUID(as_uuid=True)
_time = sa.DateTime(timezone=True)


def upgrade() -> None:
    op.create_table(
        "explorations",
        sa.Column("id", _uuid, primary_key=True),
        sa.Column("device_id", _uuid, sa.ForeignKey("devices.id"), nullable=False),
        sa.Column("kind", sa.String(10), nullable=False),
        sa.Column("ecu_address", sa.Integer()),
        sa.Column("started_at", _time, nullable=False),
        sa.Column("finished_at", _time),
        sa.Column("next_identifier", sa.Integer()),
        sa.Column("voltage_v", sa.Float()),
        sa.Column("message", sa.String(200)),
    )
    op.create_index("ix_explorations_device_id", "explorations", ["device_id"])
    op.create_index("ix_explorations_started_at", "explorations", ["started_at"])
    op.create_table(
        "exploration_entries",
        sa.Column(
            "exploration_id", _uuid, sa.ForeignKey("explorations.id", ondelete="CASCADE"), primary_key=True
        ),
        sa.Column("ecu_address", sa.Integer(), primary_key=True),
        sa.Column("service", sa.Integer(), primary_key=True),
        sa.Column("identifier", sa.Integer(), primary_key=True),
        sa.Column("name", sa.String(100), nullable=False),
        sa.Column("raw", sa.String(1024), nullable=False),
        sa.Column("decoded", sa.String(300)),
    )


def downgrade() -> None:
    op.drop_table("exploration_entries")
    op.drop_table("explorations")
