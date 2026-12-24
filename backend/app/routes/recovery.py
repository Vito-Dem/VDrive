import logging
import time
import uuid

from fastapi import APIRouter, BackgroundTasks, HTTPException, Request, status

from app.accounts import find_user, revoke_devices
from app.config import get_settings
from app.db import get_sessionmaker
from app.deps import Session, require_same_origin
from app.mail import MailError, send_mail
from app.models import User, audit
from app.passwords import hash_password, normalize_username, valid_email
from app.rate_limit import client_key, login_limiter, user_limiter
from app.schemas import PasswordForgot, PasswordRecovery
from app.security import create_reset_token, read_reset_token, reset_token_matches

# Password dimenticata, dal sito e senza sessione.
router = APIRouter(prefix="/v1/web/password", tags=["recovery"])
logger = logging.getLogger("vdrive.recovery")

# Attesa minima tra due email allo stesso utente.
COOLDOWN_SECONDS = 120
last_sent: dict[uuid.UUID, float] = {}


async def send_reset_link(email: str) -> None:
    async with get_sessionmaker()() as session:
        user = await find_user(session, email)
        if user is None or user.disabled_at is not None:
            return
        now = time.monotonic()
        if user.id in last_sent and now - last_sent[user.id] < COOLDOWN_SECONDS:
            return
        last_sent[user.id] = now
        try:
            await _send(user)
        except MailError as error:
            # Nessuna email partita: si può riprovare subito.
            del last_sent[user.id]
            logger.error("Password dimenticata, email non inviata: %s", error)
            return
        session.add(audit("password_reset_sent", user_id=user.id))
        await session.commit()


async def _send(user: User) -> None:
    settings = get_settings()
    if not settings.public_url:
        raise MailError("manca VDRIVE_PUBLIC_URL")
    # Dopo il # il browser non invia nulla: il token non finisce nei log del tunnel né del server.
    token = create_reset_token(user.id, user.username, user.password_hash)
    link = f"{settings.public_url.rstrip('/')}/#/reimposta-password?token={token}"
    minutes = settings.reset_token_seconds // 60
    note = (
        f"Il link vale {minutes} minuti e si può usare una volta sola. "
        "Se non l'hai chiesta tu, ignora questa email: la password attuale resta valida."
    )
    await send_mail(
        user.username,
        "Nuova password per VDrive",
        f'<p>È stata chiesta una nuova password per VDrive.</p><p><a href="{link}">Scegli una nuova password</a></p><p>{note}</p>',
        f"È stata chiesta una nuova password per VDrive.\n\nPer sceglierla apri: {link}\n\n{note}\n",
    )


@router.post("/forgot", status_code=status.HTTP_204_NO_CONTENT)
async def forgot_password(body: PasswordForgot, request: Request, background: BackgroundTasks) -> None:
    require_same_origin(request)
    login_limiter.check(client_key(request))
    email = normalize_username(body.email)
    if valid_email(email):
        # L'utente si cerca dopo aver risposto: né la risposta né la sua durata rivelano se l'email esiste.
        background.add_task(send_reset_link, email)


@router.post("/reset", status_code=status.HTTP_204_NO_CONTENT)
async def reset_password(body: PasswordRecovery, request: Request, session: Session) -> None:
    require_same_origin(request)
    login_limiter.check(client_key(request))
    user_id = read_reset_token(body.token)
    # Il blocco sulla riga impedisce di usare due volte lo stesso link con richieste contemporanee.
    user = await session.get(User, user_id, with_for_update=True) if user_id else None
    if (
        user is None
        or user.disabled_at is not None
        or not reset_token_matches(body.token, user.username, user.password_hash)
    ):
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "Il link non è valido, è scaduto o è già stato usato")
    user.password_hash = await hash_password(body.password)
    await revoke_devices(session, user.id)
    session.add(audit("password_recovered", user_id=user.id))
    await session.commit()
    user_limiter.forget(user.username)
