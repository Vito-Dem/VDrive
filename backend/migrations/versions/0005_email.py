"""Email al posto del nome utente: serve una colonna più lunga

I nomi utente già presenti restano validi finché ognuno non imposta la propria email.

Revision ID: 0005
Revises: 0004
"""
import sqlalchemy as sa
from alembic import op

revision = "0005"
down_revision = "0004"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.alter_column("users", "username", type_=sa.String(254), existing_type=sa.String(40), existing_nullable=False)


def downgrade() -> None:
    op.alter_column("users", "username", type_=sa.String(40), existing_type=sa.String(254), existing_nullable=False)
