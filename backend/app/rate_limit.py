import time
from collections import defaultdict, deque

from fastapi import HTTPException, Request, status


class RateLimiter:
    """Limite in memoria: adatto a un solo processo, come previsto per questo server."""

    def __init__(self, limit: int, window_seconds: int) -> None:
        self.limit = limit
        self.window_seconds = window_seconds
        self._hits: dict[str, deque[float]] = defaultdict(deque)

    def check(self, key: str) -> None:
        now = time.monotonic()
        hits = self._hits[key]
        while hits and now - hits[0] >= self.window_seconds:
            hits.popleft()
        if len(hits) >= self.limit:
            raise HTTPException(
                status.HTTP_429_TOO_MANY_REQUESTS,
                "Troppi tentativi",
                headers={"Retry-After": str(self.window_seconds)},
            )
        hits.append(now)

    def reset(self) -> None:
        self._hits.clear()


pair_limiter = RateLimiter(limit=5, window_seconds=300)
refresh_limiter = RateLimiter(limit=30, window_seconds=60)


def client_key(request: Request) -> str:
    return request.client.host if request.client else "unknown"
