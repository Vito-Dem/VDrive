import uuid

from fastapi import APIRouter, HTTPException, status
from sqlalchemy import select
from sqlalchemy.exc import IntegrityError

from app.accounts import revoke_devices
from app.deps import AdminSession, Session, WebSession
from app.models import Device, User, audit, utc_now
from app.passwords import hash_password
from app.rate_limit import user_limiter
from app.schemas import DeviceOut, PasswordReset, UserCreate, UserOut, UserStatus

# Gestione utenti, solo dal sito e solo per gli amministratori: non dà accesso ai dati degli altri.
router = APIRouter(prefix="/v1/web/users", tags=["users"])


def _user_out(user: User, devices: list[Device], current: WebSession) -> UserOut:
    return UserOut(
        id=user.id,
        username=user.username,
        is_admin=user.is_admin,
        created_at=user.created_at,
        disabled=user.disabled_at is not None,
        devices=[
            DeviceOut.model_validate(device).model_copy(update={"current": device.id == current.device.id})
            for device in devices
        ],
    )


async def _other_user(session: Session, admin: WebSession, user_id: uuid.UUID) -> User:
    # Vietare le modifiche a sé stessi garantisce anche che resti sempre un amministratore attivo.
    if user_id == admin.user.id:
        raise HTTPException(status.HTTP_409_CONFLICT, "Non puoi farlo sul tuo utente")
    user = await session.get(User, user_id)
    if user is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Utente non trovato")
    return user


@router.get("", response_model=list[UserOut])
async def list_users(admin: AdminSession, session: Session) -> list[UserOut]:
    users = (await session.execute(select(User).order_by(User.username))).scalars().all()
    devices: dict[uuid.UUID, list[Device]] = {user.id: [] for user in users}
    query = select(Device).where(Device.revoked_at.is_(None)).order_by(Device.created_at.desc())
    for device in (await session.execute(query)).scalars():
        devices.setdefault(device.user_id, []).append(device)
    return [_user_out(user, devices[user.id], admin) for user in users]


@router.post("", response_model=UserOut, status_code=status.HTTP_201_CREATED)
async def create_user(body: UserCreate, admin: AdminSession, session: Session) -> UserOut:
    user = User(username=body.username, password_hash=await hash_password(body.password), is_admin=body.is_admin)
    session.add(user)
    try:
        await session.flush()
    except IntegrityError as error:
        raise HTTPException(status.HTTP_409_CONFLICT, "Nome utente già usato") from error
    session.add(audit("user_created", admin.device, user_id=user.id))
    await session.commit()
    return _user_out(user, [], admin)


@router.post("/{user_id}/password", status_code=status.HTTP_204_NO_CONTENT)
async def reset_password(user_id: uuid.UUID, body: PasswordReset, admin: AdminSession, session: Session) -> None:
    user = await _other_user(session, admin, user_id)
    user.password_hash = await hash_password(body.password)
    await revoke_devices(session, user.id)
    session.add(audit("password_reset", admin.device, user_id=user.id))
    await session.commit()
    user_limiter.forget(user.username)


@router.put("/{user_id}/status", status_code=status.HTTP_204_NO_CONTENT)
async def set_status(user_id: uuid.UUID, body: UserStatus, admin: AdminSession, session: Session) -> None:
    """Un utente disattivato perde subito l'accesso; dati e dispositivi restano per quando si riattiva."""
    user = await _other_user(session, admin, user_id)
    user.disabled_at = utc_now() if body.disabled else None
    session.add(audit("user_disabled" if body.disabled else "user_enabled", admin.device, user_id=user.id))
    await session.commit()
