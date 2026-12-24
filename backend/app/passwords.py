import asyncio
import re
from concurrent.futures import ThreadPoolExecutor

from argon2 import PasswordHasher
from argon2.exceptions import InvalidHashError, VerificationError

MIN_PASSWORD = 10
MAX_PASSWORD = 128
MAX_EMAIL = 254
EMAIL_PATTERN = r"[a-z0-9._%+'-]+@[a-z0-9-]+(\.[a-z0-9-]+)*\.[a-z]{2,}"

# Non è un hash valido: nessuna password può corrispondere.
NO_PASSWORD = "!"  # nosec B105

_hasher = PasswordHasher()
# Ogni calcolo usa 64 MiB: due alla volta bastano e una raffica di accessi non esaurisce la memoria.
_executor = ThreadPoolExecutor(max_workers=2, thread_name_prefix="argon2")
_dummy_hash: str | None = None


def normalize_username(value: str) -> str:
    return value.strip().lower()


def valid_email(value: str) -> bool:
    return len(value) <= MAX_EMAIL and re.fullmatch(EMAIL_PATTERN, value) is not None


def _verify(password_hash: str | None, password: str) -> bool:
    global _dummy_hash
    if password_hash is None or password_hash == NO_PASSWORD:
        # Stesso tempo di un utente reale: la durata della risposta non rivela quali nomi esistono.
        _dummy_hash = _dummy_hash or _hasher.hash("nessun-utente")
        password_hash, usable = _dummy_hash, False
    else:
        usable = True
    try:
        return _hasher.verify(password_hash, password) and usable
    except (VerificationError, InvalidHashError):
        return False


async def hash_password(password: str) -> str:
    return await asyncio.get_running_loop().run_in_executor(_executor, _hasher.hash, password)


async def verify_password(password_hash: str | None, password: str) -> bool:
    return await asyncio.get_running_loop().run_in_executor(_executor, _verify, password_hash, password)
