from urllib.parse import urlsplit

from fastapi import APIRouter, HTTPException, Request, Response, status

from app.config import get_settings
from app.deps import WEB_COOKIE, CurrentDevice, Session
from app.models import AuditLog, Device, utc_now
from app.routes.auth import consume_pairing_code
from app.schemas import WebLoginRequest, WebSessionOut
from app.security import create_web_token, read_web_token

router = APIRouter(prefix="/v1/web", tags=["web"])


def _require_same_origin(request: Request) -> None:
    """Il cookie è SameSite=Strict; il controllo dell'origine è una seconda barriera."""
    origin = request.headers.get("origin")
    if origin is None or urlsplit(origin).netloc != request.headers.get("host"):
        raise HTTPException(status.HTTP_403_FORBIDDEN, "Origine non consentita")


@router.post("/login", status_code=status.HTTP_204_NO_CONTENT)
async def login(body: WebLoginRequest, request: Request, response: Response, session: Session) -> None:
    _require_same_origin(request)
    device = await consume_pairing_code(session, request, body.code, body.device_name)
    session.add(AuditLog(action="web_login", device_id=device.id))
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
async def current_session(device: CurrentDevice) -> WebSessionOut:
    return WebSessionOut(device_name=device.name, created_at=device.created_at)


@router.post("/logout", status_code=status.HTTP_204_NO_CONTENT)
async def logout(request: Request, response: Response, session: Session) -> None:
    _require_same_origin(request)
    # La sessione si chiude revocando il suo dispositivo: un cookie copiato smette di valere.
    cookie = request.cookies.get(WEB_COOKIE)
    device_id = read_web_token(cookie) if cookie else None
    device = await session.get(Device, device_id) if device_id else None
    if device is not None and device.revoked_at is None:
        device.revoked_at = utc_now()
        session.add(AuditLog(action="web_logout", device_id=device.id))
        await session.commit()
    response.delete_cookie(WEB_COOKIE, path="/", secure=True, httponly=True, samesite="strict")
