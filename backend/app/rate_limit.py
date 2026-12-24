import ipaddress
import time
from collections import defaultdict, deque

from fastapi import HTTPException, Request, status

from app.config import get_settings

_MAX_KEYS = 10_000


class RateLimiter:
    """Limite in memoria: adatto a un solo processo, come previsto per questo server."""

    def __init__(self, limit: int, window_seconds: int) -> None:
        self.limit = limit
        self.window_seconds = window_seconds
        self._hits: dict[str, deque[float]] = defaultdict(deque)

    def check(self, key: str) -> None:
        now = time.monotonic()
        if len(self._hits) > _MAX_KEYS:
            self._drop_expired(now)
        hits = self._hits[key]
        while hits and now - hits[0] >= self.window_seconds:
            hits.popleft()
        if len(hits) >= self.limit:
            raise HTTPException(
                status.HTTP_429_TOO_MANY_REQUESTS,
                "Troppi tentativi: riprova tra qualche minuto",
                headers={"Retry-After": str(self.window_seconds)},
            )
        hits.append(now)

    def forget(self, key: str) -> None:
        self._hits.pop(key, None)

    def reset(self) -> None:
        self._hits.clear()

    def _drop_expired(self, now: float) -> None:
        for key in [key for key, hits in self._hits.items() if not hits or now - hits[-1] >= self.window_seconds]:
            del self._hits[key]


# Per indirizzo contano tutti gli accessi, per utente solo quelli falliti.
login_limiter = RateLimiter(limit=10, window_seconds=300)
user_limiter = RateLimiter(limit=10, window_seconds=900)
refresh_limiter = RateLimiter(limit=30, window_seconds=60)


def client_key(request: Request) -> str:
    # Cloudflare accoda l'indirizzo vero a X-Forwarded-For, quindi il primo valore lo sceglie il client.
    # Nella variante con il tunnel si legge invece l'intestazione che Cloudflare riscrive sempre.
    header = get_settings().client_ip_header
    value = request.headers.get(header) if header else None
    if value is None:
        value = request.client.host if request.client else "unknown"
    try:
        address = ipaddress.ip_address(value)
    except ValueError:
        return value[:64]
    if address.version == 6:
        # A un cliente IPv6 spetta di solito una rete /64 intera.
        return str(ipaddress.ip_network((address, 64), strict=False))
    return str(address)
