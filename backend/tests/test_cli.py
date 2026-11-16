from datetime import timedelta

import httpx
from sqlalchemy import update

from app.cli import recompute_stats
from app.db import get_sessionmaker
from app.models import TripStats
from tests.test_api import START, create_trip, sample


async def test_recompute_stats_fixes_saved_trips(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    trip_id = await create_trip(client, auth)
    batch = {"samples": [sample(index) for index in range(61)]}
    await client.post(f"/v1/trips/{trip_id}/samples/batch", headers=auth, json=batch)
    ended = (START + timedelta(minutes=1)).isoformat()
    original = (await client.post(f"/v1/trips/{trip_id}/finish", headers=auth, json={"ended_at": ended})).json()

    async with get_sessionmaker()() as session:
        await session.execute(update(TripStats).values(fuel_l=99.0, distance_km=0))
        await session.commit()

    await recompute_stats()

    fixed = (await client.get(f"/v1/trips/{trip_id}", headers=auth)).json()
    assert fixed["stats"] == original["stats"]
