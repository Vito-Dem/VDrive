import uuid
from datetime import UTC, datetime, timedelta

from fastapi import APIRouter, HTTPException, Request, status
from sqlalchemy import select, update

from app.accounts import open_device
from app.config import get_settings
from app.deps import CurrentDevice, Session
from app.models import Device, RefreshToken, User, audit, utc_now
from app.rate_limit import client_key, refresh_limiter
from app.schemas import LoginRequest, RefreshRequest, TokenResponse
from app.security import create_access_token, hash_secret, new_refresh_token

router = APIRouter(prefix="/v1/auth", tags=["auth"])


async def _issue_tokens(session: Session, device: Device, parent_id: uuid.UUID | None = None) -> TokenResponse:
    settings = get_settings()
    user = await session.get_one(User, device.user_id)
    refresh_token = new_refresh_token()
    session.add(
        RefreshToken(
            device_id=device.id,
            parent_id=parent_id,
            token_hash=hash_secret(refresh_token),
            expires_at=datetime.now(UTC) + timedelta(days=settings.refresh_token_days),
        )
    )
    return TokenResponse(
        access_token=create_access_token(device.id),
        refresh_token=refresh_token,
        expires_in=settings.access_token_seconds,
        user_id=user.id,
        username=user.username,
    )


@router.post("/login", response_model=TokenResponse)
async def login(body: LoginRequest, request: Request, session: Session) -> TokenResponse:
    device = await open_device(session, request, body.username, body.password, body.device_name)
    tokens = await _issue_tokens(session, device)
    session.add(audit("device_login", device))
    await session.commit()
    return tokens


@router.post("/refresh", response_model=TokenResponse)
async def refresh(body: RefreshRequest, request: Request, session: Session) -> TokenResponse:
    refresh_limiter.check(client_key(request))
    invalid = HTTPException(status.HTTP_401_UNAUTHORIZED, "Sessione non valida")
    token = (
        await session.execute(
            select(RefreshToken).where(RefreshToken.token_hash == hash_secret(body.refresh_token)).with_for_update()
        )
    ).scalar_one_or_none()
    if token is None:
        raise invalid

    device = await session.get(Device, token.device_id)
    if device is None or device.revoked_at is not None:
        raise invalid
    if (await session.get_one(User, device.user_id)).disabled_at is not None:
        raise invalid
    now = utc_now()
    if token.replaced_at is not None or token.confirmed_at is not None:
        # Token sostituito o superato: non può più comparire, quindi può essere stato rubato.
        device.revoked_at = now
        session.add(audit("refresh_reuse_detected", device))
        await session.commit()
        raise invalid
    if token.expires_at <= now:
        raise invalid

    if token.used_at is not None:
        # Il telefono non ha confermato il token successivo, per esempio perché la risposta
        # si è persa in una zona senza rete: lo sostituisco invece di bloccare il dispositivo.
        await session.execute(
            update(RefreshToken)
            .where(RefreshToken.parent_id == token.id, RefreshToken.replaced_at.is_(None))
            .values(replaced_at=now)
        )
        session.add(audit("refresh_retried", device))
    token.used_at = token.used_at or now
    if token.parent_id is not None:
        await session.execute(
            update(RefreshToken).where(RefreshToken.id == token.parent_id).values(confirmed_at=now)
        )
    tokens = await _issue_tokens(session, device, parent_id=token.id)
    await session.commit()
    return tokens


@router.post("/revoke", status_code=status.HTTP_204_NO_CONTENT)
async def revoke(device: CurrentDevice, session: Session) -> None:
    current = await session.merge(device)
    current.revoked_at = utc_now()
    session.add(audit("device_revoked", current))
    await session.commit()
