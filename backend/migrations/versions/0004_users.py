"""Utenti con password e dati separati per utente

Revision ID: 0004
Revises: 0003
"""
import uuid

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects.postgresql import UUID

revision = "0004"
down_revision = "0003"
branch_labels = None
depends_on = None

_uuid = UUID(as_uuid=True)
_time = sa.DateTime(timezone=True)
_OWNED = ("devices", "trips", "dtc_events", "fuel_logs", "diagnostic_scans", "clear_events", "explorations")


def upgrade() -> None:
    op.create_table(
        "users",
        sa.Column("id", _uuid, primary_key=True),
        sa.Column("username", sa.String(40), nullable=False, unique=True),
        sa.Column("password_hash", sa.String(200), nullable=False),
        sa.Column("is_admin", sa.Boolean(), nullable=False),
        sa.Column("created_at", _time, nullable=False),
        sa.Column("disabled_at", _time),
    )
    for table in _OWNED:
        op.add_column(table, sa.Column("user_id", _uuid, sa.ForeignKey("users.id")))
    op.add_column("audit_log", sa.Column("user_id", _uuid))

    # Dati e dispositivi già presenti vanno al proprietario. Finché non sceglie nome e password
    # con `python -m app.cli admin` nessuno può entrare con questo utente, ma il telefono già
    # collegato continua a sincronizzare.
    connection = op.get_bind()
    has_data = any(
        connection.execute(sa.select(sa.literal(1)).select_from(sa.table(table)).limit(1)).first() for table in _OWNED
    )
    if has_data:
        owner = uuid.uuid4()
        connection.execute(
            sa.text(
                "INSERT INTO users (id, username, password_hash, is_admin, created_at) "
                "VALUES (:id, 'admin', '!', true, now())"
            ).bindparams(sa.bindparam("id", owner, type_=_uuid))
        )
        for table in _OWNED:
            target = sa.table(table, sa.column("user_id", _uuid))
            connection.execute(sa.update(target).values(user_id=owner))

    for table in _OWNED:
        op.alter_column(table, "user_id", nullable=False)
        op.create_index(f"ix_{table}_user_id", table, ["user_id"])
    op.drop_table("pairing_codes")


def downgrade() -> None:
    op.create_table(
        "pairing_codes",
        sa.Column("id", _uuid, primary_key=True),
        sa.Column("code_hash", sa.String(64), nullable=False, unique=True),
        sa.Column("expires_at", _time, nullable=False),
        sa.Column("used_at", _time),
        sa.Column("created_at", _time, nullable=False),
    )
    op.drop_column("audit_log", "user_id")
    for table in _OWNED:
        op.drop_column(table, "user_id")
    op.drop_table("users")
