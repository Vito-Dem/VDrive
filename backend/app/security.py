import hashlib
import secrets
import uuid
from datetime import UTC, datetime, timedelta

import jwt

from app.config import get_settings

_ALGORITHM = "HS256"
_AUDIENCE = "vdrive-api"
_WEB_AUDIENCE = "vdrive-web"
_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"


def hash_secret(value: str) -> str:
    """I token sono casuali e lunghi, quindi basta SHA-256: non servono hash lenti."""
    return hashlib.sha256(value.encode()).hexdigest()


def new_refresh_token() -> str:
    return secrets.token_urlsafe(48)


def new_pairing_code() -> str:
    code = "".join(secrets.choice(_CODE_ALPHABET) for _ in range(12))
    return f"{code[:4]}-{code[4:8]}-{code[8:]}"


def normalize_pairing_code(value: str) -> str:
    clean = value.upper().replace("-", "").replace(" ", "")
    return f"{clean[:4]}-{clean[4:8]}-{clean[8:]}"


def _create_token(device_id: uuid.UUID, audience: str, lifetime: timedelta) -> str:
    now = datetime.now(UTC)
    payload = {"sub": str(device_id), "aud": audience, "iat": now, "exp": now + lifetime}
    return jwt.encode(payload, get_settings().jwt_secret, algorithm=_ALGORITHM)


def _read_token(token: str, audience: str) -> uuid.UUID | None:
    try:
        payload = jwt.decode(
            token,
            get_settings().jwt_secret,
            algorithms=[_ALGORITHM],
            audience=audience,
            options={"require": ["exp", "sub", "aud"]},
        )
        return uuid.UUID(payload["sub"])
    except (jwt.InvalidTokenError, ValueError):
        return None


def create_access_token(device_id: uuid.UUID) -> str:
    return _create_token(device_id, _AUDIENCE, timedelta(seconds=get_settings().access_token_seconds))


def read_access_token(token: str) -> uuid.UUID | None:
    return _read_token(token, _AUDIENCE)


def create_web_token(device_id: uuid.UUID) -> str:
    """Sessione del browser: un audience diverso impedisce di usarla come token dell'app."""
    return _create_token(device_id, _WEB_AUDIENCE, timedelta(days=get_settings().web_session_days))


def read_web_token(token: str) -> uuid.UUID | None:
    return _read_token(token, _WEB_AUDIENCE)
