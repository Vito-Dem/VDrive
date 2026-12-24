import argparse
import asyncio
import getpass
import sys
import uuid
from datetime import UTC, datetime

from sqlalchemy import select

from app.accounts import find_user, revoke_devices
from app.db import get_sessionmaker
from app.models import Device, Sample, Trip, TripStats, User, audit
from app.passwords import MAX_PASSWORD, MIN_PASSWORD, NO_PASSWORD, hash_password, normalize_username, valid_email
from app.stats import compute_trip_stats


def _password_problem(password: str) -> str | None:
    if MIN_PASSWORD <= len(password) <= MAX_PASSWORD:
        return None
    return f"La password deve avere da {MIN_PASSWORD} a {MAX_PASSWORD} caratteri"


def read_password() -> str:
    """Dal terminale la chiede finché non va bene, senza mostrarla; negli script la legge dallo standard input."""
    if not sys.stdin.isatty():
        password = sys.stdin.readline().rstrip("\r\n")
        if problem := _password_problem(password):
            raise SystemExit(problem)
        return password
    print(f"Almeno {MIN_PASSWORD} caratteri. Mentre scrivi non compare nulla: è normale.")
    while True:
        password = getpass.getpass("Password: ")
        problem = _password_problem(password)
        if problem is None and getpass.getpass("Ripeti la password: ") != password:
            problem = "Le password non coincidono"
        if problem is None:
            return password
        print(f"{problem}. Riprova.")


async def set_admin(username: str, password: str) -> None:
    """Crea l'amministratore, oppure reimposta la password e riattiva l'utente se esiste già."""
    username = normalize_username(username)
    password_hash = await hash_password(password)
    async with get_sessionmaker()() as session:
        user = await find_user(session, username)
        # Un utente nato con un nome si può ancora reimpostare; per crearne uno serve l'email.
        if user is None and not valid_email(username):
            raise SystemExit("Email non valida")
        # Proprietario creato dalla migrazione per i dati già presenti: manca solo di nome e password.
        owner = (await session.execute(select(User).where(User.password_hash == NO_PASSWORD))).scalar_one_or_none()
        if owner is not None:
            if user is not None and user.id != owner.id:
                raise SystemExit("Email già usata")
            owner.username = username
            owner.password_hash = password_hash
            user, action = owner, "admin_created"
            message = f"Amministratore {username} creato: dati e dispositivi già presenti sono suoi"
        elif user is None:
            # Con un secondo utente i viaggi già salvati sembrerebbero spariti.
            admins = await session.execute(select(User.username).where(User.is_admin, User.username.not_like("%@%")))
            if (old := admins.scalars().first()) is not None:
                raise SystemExit(f"L'amministratore {old} non ha ancora un'email: impostala con set-email {old} {username}")
            user = User(username=username, password_hash=password_hash, is_admin=True)
            session.add(user)
            await session.flush()
            action = "admin_created"
            message = f"Amministratore {username} creato"
        else:
            user.password_hash = password_hash
            user.is_admin = True
            user.disabled_at = None
            await revoke_devices(session, user.id)
            action = "password_reset"
            message = f"Password di {username} reimpostata: i suoi dispositivi devono accedere di nuovo"
        session.add(audit(action, user_id=user.id))
        await session.commit()
    print(message)


async def set_email(username: str, email: str) -> None:
    """Imposta o corregge l'email di un utente: password, dati e dispositivi non cambiano."""
    email = normalize_username(email)
    if not valid_email(email):
        raise SystemExit("Email non valida")
    async with get_sessionmaker()() as session:
        user = await find_user(session, normalize_username(username))
        if user is None:
            raise SystemExit("Utente non trovato")
        if await find_user(session, email) is not None:
            raise SystemExit("Email già usata")
        user.username = email
        session.add(audit("email_changed", user_id=user.id))
        await session.commit()
    print(f"Ora {username} accede con {email}")


async def list_users() -> None:
    async with get_sessionmaker()() as session:
        for user in (await session.execute(select(User).order_by(User.username))).scalars():
            role = "admin" if user.is_admin else "utente"
            state = "disattivato" if user.disabled_at else "senza password" if user.password_hash == NO_PASSWORD else "attivo"
            print(f"{user.username:40}  {role:6}  {state}")


async def list_devices() -> None:
    async with get_sessionmaker()() as session:
        query = select(Device, User.username).join(User, User.id == Device.user_id).order_by(Device.created_at)
        for device, username in (await session.execute(query)).all():
            state = "revocato" if device.revoked_at else "attivo"
            print(f"{device.id}  {state:8}  {username}  {device.name}  ultimo accesso: {device.last_seen_at}")


async def revoke_device(device_id: uuid.UUID) -> None:
    async with get_sessionmaker()() as session:
        device = await session.get(Device, device_id)
        if device is None:
            raise SystemExit("Dispositivo non trovato")
        device.revoked_at = datetime.now(UTC)
        session.add(audit("device_revoked", device))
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
        session.add(audit("stats_recomputed"))
        await session.commit()
    print(f"Viaggi ricalcolati: {len(trips)}")


def main() -> None:
    parser = argparse.ArgumentParser(prog="vdrive")
    commands = parser.add_subparsers(dest="command", required=True)
    admin = commands.add_parser("admin", help="Crea l'amministratore o ne reimposta la password")
    admin.add_argument("username", metavar="email")
    email = commands.add_parser("set-email", help="Imposta o corregge l'email di un utente")
    email.add_argument("username", metavar="attuale", help="Email o nome utente attuale")
    email.add_argument("email", metavar="nuova")
    commands.add_parser("users", help="Elenca gli utenti")
    commands.add_parser("devices", help="Elenca i dispositivi")
    revoke = commands.add_parser("revoke", help="Revoca un dispositivo")
    revoke.add_argument("device_id", type=uuid.UUID)
    commands.add_parser("recompute-stats", help="Ricalcola le statistiche dei viaggi")
    args = parser.parse_args()

    if args.command == "admin":
        asyncio.run(set_admin(args.username, read_password()))
    elif args.command == "set-email":
        asyncio.run(set_email(args.username, args.email))
    elif args.command == "users":
        asyncio.run(list_users())
    elif args.command == "devices":
        asyncio.run(list_devices())
    elif args.command == "recompute-stats":
        asyncio.run(recompute_stats())
    else:
        asyncio.run(revoke_device(args.device_id))


if __name__ == "__main__":
    main()
