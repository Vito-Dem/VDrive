import uuid

from fastapi import APIRouter, HTTPException, Request, Response, status
from sqlalchemy import select
from sqlalchemy.exc import IntegrityError

from app.accounts import open_device, revoke_devices
from app.config import get_settings
from app.deps import WEB_COOKIE, CurrentWebSession, Session, require_same_origin
from app.models import Device, audit, utc_now
from app.passwords import hash_password, verify_password
from app.rate_limit import user_limiter
from app.schemas import DeviceOut, EmailChange, LoginRequest, PasswordChange, WebSessionOut
from app.security import create_web_token, read_web_token

router = APIRouter(prefix="/v1/web", tags=["web"])


@router.post("/login", status_code=status.HTTP_204_NO_CONTENT)
async def login(body: LoginRequest, request: Request, response: Response, session: Session) -> None:
    require_same_origin(request)
    device = await open_device(session, request, body.username, body.password, body.device_name)
    session.add(audit("web_login", device))
    await session.commit()
    response.set_cookie(
        WEB_COOKIE,
        create_web_token(device.id),
        max_age=get_settings().web_session_days * 86400,
        path="/",
        secure=True,
        httponly=True,
        samesite="strict",
    )


@router.get("/session", response_model=WebSessionOut)
async def current_session(current: CurrentWebSession) -> WebSessionOut:
    return WebSessionOut(
        username=current.user.username,
        is_admin=current.user.is_admin,
        device_name=current.device.name,
        created_at=current.device.created_at,
    )


@router.post("/logout", status_code=status.HTTP_204_NO_CONTENT)
async def logout(request: Request, response: Response, session: Session) -> None:
    require_same_origin(request)
    # La sessione si chiude revocando il suo dispositivo: un cookie copiato smette di valere.
    cookie = request.cookies.get(WEB_COOKIE)
    device_id = read_web_token(cookie) if cookie else None
    device = await session.get(Device, device_id) if device_id else None
    if device is not None and device.revoked_at is None:
        device.revoked_at = utc_now()
        session.add(audit("web_logout", device))
        await session.commit()
    response.delete_cookie(WEB_COOKIE, path="/", secure=True, httponly=True, samesite="strict")


@router.post("/password", status_code=status.HTTP_204_NO_CONTENT)
async def change_password(body: PasswordChange, current: CurrentWebSession, session: Session) -> None:
    # Stesso limite dell'accesso: una sessione lasciata aperta non serve a indovinare la password.
    user_limiter.check(current.user.username)
    if not await verify_password(current.user.password_hash, body.current_password):
        raise HTTPException(status.HTTP_403_FORBIDDEN, "La password attuale non è corretta")
    user_limiter.forget(current.user.username)
    current.user.password_hash = await hash_password(body.new_password)
    await revoke_devices(session, current.user.id, keep=current.device.id)
    session.add(audit("password_changed", current.device))
    await session.commit()


@router.post("/email", status_code=status.HTTP_204_NO_CONTENT)
async def change_email(body: EmailChange, current: CurrentWebSession, session: Session) -> None:
    """Chi controlla l'email può reimpostare la password: per cambiarla serve quella attuale."""
    previous = current.user.username
    user_limiter.check(previous)
    if not await verify_password(current.user.password_hash, body.current_password):
        raise HTTPException(status.HTTP_403_FORBIDDEN, "La password attuale non è corretta")
    user_limiter.forget(previous)
    current.user.username = body.email
    session.add(audit("email_changed", current.device))
    try:
        await session.commit()
    except IntegrityError as error:
        raise HTTPException(status.HTTP_409_CONFLICT, "Email già usata") from error


@router.get("/devices", response_model=list[DeviceOut])
async def list_devices(current: CurrentWebSession, session: Session) -> list[DeviceOut]:
    devices = await session.execute(
        select(Device)
        .where(Device.user_id == current.user.id, Device.revoked_at.is_(None))
        .order_by(Device.created_at.desc())
    )
    return [
        DeviceOut.model_validate(device).model_copy(update={"current": device.id == current.device.id})
        for device in devices.scalars()
    ]


@router.post("/devices/{device_id}/revoke", status_code=status.HTTP_204_NO_CONTENT)
async def revoke_device(device_id: uuid.UUID, current: CurrentWebSession, session: Session) -> None:
    """Ognuno scollega i propri dispositivi, l'amministratore anche quelli degli altri."""
    device = await session.get(Device, device_id)
    if device is None or (device.user_id != current.user.id and not current.user.is_admin):
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Dispositivo non trovato")
    if device.revoked_at is None:
        device.revoked_at = utc_now()
        session.add(audit("device_revoked", current.device, user_id=device.user_id))
        await session.commit()
