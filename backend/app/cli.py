import argparse
import asyncio
import uuid
from datetime import UTC, datetime, timedelta

from sqlalchemy import select

from app.config import get_settings
from app.db import get_sessionmaker
from app.models import AuditLog, Device, PairingCode, Sample, Trip, TripStats
from app.security import hash_secret, new_pairing_code
from app.stats import compute_trip_stats


async def create_pairing_code() -> None:
    settings = get_settings()
    code = new_pairing_code()
    expires_at = datetime.now(UTC) + timedelta(seconds=settings.pairing_code_seconds)
    async with get_sessionmaker()() as session:
        session.add(PairingCode(code_hash=hash_secret(code), expires_at=expires_at))
        session.add(AuditLog(action="pairing_code_created"))
        await session.commit()
    print(f"Codice: {code}\nScade: {expires_at.isoformat(timespec='seconds')}")


async def list_devices() -> None:
    async with get_sessionmaker()() as session:
        for device in (await session.execute(select(Device).order_by(Device.created_at))).scalars():
            state = "revocato" if device.revoked_at else "attivo"
            print(f"{device.id}  {state:8}  {device.name}  ultimo accesso: {device.last_seen_at}")


async def revoke_device(device_id: uuid.UUID) -> None:
    async with get_sessionmaker()() as session:
        device = await session.get(Device, device_id)
        if device is None:
            raise SystemExit("Dispositivo non trovato")
        device.revoked_at = datetime.now(UTC)
        session.add(AuditLog(action="device_revoked", device_id=device.id))
        await session.commit()
    print("Dispositivo revocato")


async def recompute_stats() -> None:
    """Ricalcola le statistiche dei viaggi conclusi, dopo una correzione dei calcoli."""
    async with get_sessionmaker()() as session:
        trips = (await session.execute(select(Trip).where(Trip.ended_at.is_not(None)))).scalars().all()
        for trip in trips:
            samples = (await session.execute(select(Sample).where(Sample.trip_id == trip.id))).scalars().all()
            computed = compute_trip_stats(list(samples))
            stats = await session.get(TripStats, trip.id) or TripStats(trip_id=trip.id)
            for name, value in computed.__dict__.items():
                setattr(stats, name, value)
            stats.computed_at = datetime.now(UTC)
            session.add(stats)
        session.add(AuditLog(action="stats_recomputed"))
        await session.commit()
    print(f"Viaggi ricalcolati: {len(trips)}")


def main() -> None:
    parser = argparse.ArgumentParser(prog="vdrive")
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("pair-code", help="Crea un codice monouso per abbinare il telefono")
    commands.add_parser("devices", help="Elenca i dispositivi")
    revoke = commands.add_parser("revoke", help="Revoca un dispositivo")
    revoke.add_argument("device_id", type=uuid.UUID)
    commands.add_parser("recompute-stats", help="Ricalcola le statistiche dei viaggi")
    args = parser.parse_args()

    if args.command == "pair-code":
        asyncio.run(create_pairing_code())
    elif args.command == "devices":
        asyncio.run(list_devices())
    elif args.command == "recompute-stats":
        asyncio.run(recompute_stats())
    else:
        asyncio.run(revoke_device(args.device_id))


if __name__ == "__main__":
    main()
