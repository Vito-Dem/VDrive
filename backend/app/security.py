import hashlib
import hmac
import secrets
import uuid
from datetime import UTC, datetime, timedelta
from typing import Any

import jwt

from app.config import get_settings

_ALGORITHM = "HS256"
_AUDIENCE = "vdrive-api"
_WEB_AUDIENCE = "vdrive-web"
_RESET_AUDIENCE = "vdrive-reset"


def hash_secret(value: str) -> str:
    """I token sono casuali e lunghi, quindi basta SHA-256: non servono hash lenti."""
    return hashlib.sha256(value.encode()).hexdigest()


def new_refresh_token() -> str:
    return secrets.token_urlsafe(48)


def _create_token(subject: uuid.UUID, audience: str, lifetime: timedelta, **claims: str) -> str:
    now = datetime.now(UTC)
    payload = {**claims, "sub": str(subject), "aud": audience, "iat": now, "exp": now + lifetime}
    return jwt.encode(payload, get_settings().jwt_secret, algorithm=_ALGORITHM)


def _read_claims(token: str, audience: str) -> dict[str, Any] | None:
    try:
        return jwt.decode(
            token,
            get_settings().jwt_secret,
            algorithms=[_ALGORITHM],
            audience=audience,
            options={"require": ["exp", "sub", "aud"]},
        )
    except jwt.InvalidTokenError:
        return None


def _read_token(token: str, audience: str) -> uuid.UUID | None:
    claims = _read_claims(token, audience)
    try:
        return uuid.UUID(claims["sub"]) if claims else None
    except ValueError:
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


def _account_state(username: str, password_hash: str) -> str:
    return hmac.new(get_settings().jwt_secret.encode(), f"{username}\n{password_hash}".encode(), "sha256").hexdigest()


def create_reset_token(user_id: uuid.UUID, username: str, password_hash: str) -> str:
    """Link di recupero: è legato a email e password attuali, quindi smette di valere appena una cambia."""
    lifetime = timedelta(seconds=get_settings().reset_token_seconds)
    return _create_token(user_id, _RESET_AUDIENCE, lifetime, state=_account_state(username, password_hash))


def read_reset_token(token: str) -> uuid.UUID | None:
    return _read_token(token, _RESET_AUDIENCE)


def reset_token_matches(token: str, username: str, password_hash: str) -> bool:
    claims = _read_claims(token, _RESET_AUDIENCE)
    return claims is not None and hmac.compare_digest(str(claims.get("state")), _account_state(username, password_hash))
