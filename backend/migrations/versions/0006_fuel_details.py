"""Rifornimenti: prezzo al litro e dettagli facoltativi

Revision ID: 0006
Revises: 0005
"""
import sqlalchemy as sa
from alembic import op

revision = "0006"
down_revision = "0005"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("fuel_logs", sa.Column("price_eur_l", sa.Float()))
    op.alter_column("fuel_logs", "liters", existing_type=sa.Float(), nullable=True)
    op.alter_column("fuel_logs", "odometer_km", existing_type=sa.Integer(), nullable=True)
    op.execute(
        "UPDATE fuel_logs SET price_eur_l = round((total_eur / liters)::numeric, 3) WHERE total_eur > 0 AND liters > 0"
    )


def downgrade() -> None:
    # Lo schema precedente non può contenere rifornimenti senza litri o chilometri.
    op.execute("DELETE FROM fuel_logs WHERE liters IS NULL OR odometer_km IS NULL")
    op.alter_column("fuel_logs", "odometer_km", existing_type=sa.Integer(), nullable=False)
    op.alter_column("fuel_logs", "liters", existing_type=sa.Float(), nullable=False)
    op.drop_column("fuel_logs", "price_eur_l")
