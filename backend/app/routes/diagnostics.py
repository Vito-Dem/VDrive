import uuid
from typing import Annotated

from fastapi import APIRouter, Query
from sqlalchemy import func, select
from sqlalchemy.dialects.postgresql import insert

from app.deps import CurrentDevice, Session, get_owned
from app.models import ClearEvent, Device, DiagnosticScan, Exploration, ExplorationEntry, audit
from app.schemas import (
    BatchResult,
    ClearEventIn,
    ClearEventOut,
    DiagnosticScanIn,
    DiagnosticScanOut,
    ExplorationEntryBatch,
    ExplorationEntryIn,
    ExplorationIn,
    ExplorationOut,
)

# Il server conserva soltanto: scansioni e cancellazioni avvengono sul telefono, collegato all'auto.
router = APIRouter(prefix="/v1/diagnostics", tags=["diagnostics"])


@router.post("/scans", response_model=DiagnosticScanOut)
async def add_scan(body: DiagnosticScanIn, device: CurrentDevice, session: Session) -> DiagnosticScan:
    values = body.model_dump(mode="json", exclude={"id", "started_at", "finished_at"})
    await session.execute(
        insert(DiagnosticScan)
        .values(
            id=body.id,
            user_id=device.user_id,
            device_id=device.id,
            started_at=body.started_at,
            finished_at=body.finished_at,
            **values,
        )
        .on_conflict_do_nothing()
    )
    await session.commit()
    return await get_owned(session, device, DiagnosticScan, body.id, "Scansione non trovata")


@router.get("/scans", response_model=list[DiagnosticScanOut])
async def list_scans(
    device: CurrentDevice,
    session: Session,
    limit: Annotated[int, Query(ge=1, le=100)] = 20,
) -> list[DiagnosticScan]:
    query = (
        select(DiagnosticScan)
        .where(DiagnosticScan.user_id == device.user_id)
        .order_by(DiagnosticScan.started_at.desc())
        .limit(limit)
    )
    return list((await session.execute(query)).scalars())


@router.post("/clears", response_model=ClearEventOut)
async def add_clear(body: ClearEventIn, device: CurrentDevice, session: Session) -> ClearEvent:
    values = body.model_dump(mode="json", exclude={"id", "at"})
    result = await session.execute(
        insert(ClearEvent)
        .values(id=body.id, user_id=device.user_id, device_id=device.id, at=body.at, **values)
        .on_conflict_do_nothing()
        .returning(ClearEvent.id)
    )
    if result.first() is not None:
        session.add(audit("dtc_clear_success" if body.success else "dtc_clear_failed", device))
    await session.commit()
    return await get_owned(session, device, ClearEvent, body.id, "Cancellazione non trovata")


@router.get("/clears", response_model=list[ClearEventOut])
async def list_clears(
    device: CurrentDevice,
    session: Session,
    limit: Annotated[int, Query(ge=1, le=500)] = 100,
) -> list[ClearEvent]:
    query = (
        select(ClearEvent)
        .where(ClearEvent.user_id == device.user_id)
        .order_by(ClearEvent.at.desc())
        .limit(limit)
    )
    return list((await session.execute(query)).scalars())


@router.put("/explorations/{exploration_id}", response_model=ExplorationOut)
async def save_exploration(
    exploration_id: uuid.UUID, body: ExplorationIn, device: CurrentDevice, session: Session
) -> ExplorationOut:
    """Crea o aggiorna l'esplorazione: la scansione completa la rimanda a ogni blocco letto."""
    values = body.model_dump()
    await session.execute(
        insert(Exploration)
        .values(id=exploration_id, user_id=device.user_id, device_id=device.id, **values)
        .on_conflict_do_update(
            index_elements=[Exploration.id], set_=values, where=Exploration.user_id == device.user_id
        )
    )
    await session.commit()
    return await _exploration_out(session, device, exploration_id)


async def _exploration_out(session: Session, device: Device, exploration_id: uuid.UUID) -> ExplorationOut:
    exploration = await get_owned(session, device, Exploration, exploration_id, "Esplorazione non trovata")
    count = await session.scalar(
        select(func.count()).select_from(ExplorationEntry).where(ExplorationEntry.exploration_id == exploration_id)
    )
    return ExplorationOut.model_validate(exploration).model_copy(update={"entries": count or 0})


@router.post("/explorations/{exploration_id}/entries", response_model=BatchResult)
async def add_exploration_entries(
    exploration_id: uuid.UUID, body: ExplorationEntryBatch, device: CurrentDevice, session: Session
) -> BatchResult:
    await get_owned(session, device, Exploration, exploration_id, "Esplorazione non trovata")
    values = [{"exploration_id": exploration_id, **entry.model_dump()} for entry in body.entries]
    statement = insert(ExplorationEntry).values(values)
    result = await session.execute(
        statement.on_conflict_do_update(
            index_elements=["exploration_id", "ecu_address", "service", "identifier"],
            set_={
                "name": statement.excluded.name,
                "raw": statement.excluded.raw,
                "decoded": statement.excluded.decoded,
            },
        ).returning(ExplorationEntry.identifier)
    )
    stored = len(result.all())
    await session.commit()
    return BatchResult(received=len(body.entries), stored=stored)


@router.get("/explorations", response_model=list[ExplorationOut])
async def list_explorations(
    device: CurrentDevice,
    session: Session,
    limit: Annotated[int, Query(ge=1, le=100)] = 30,
) -> list[ExplorationOut]:
    query = (
        select(Exploration.id)
        .where(Exploration.user_id == device.user_id)
        .order_by(Exploration.started_at.desc())
        .limit(limit)
    )
    return [await _exploration_out(session, device, row) for row in (await session.execute(query)).scalars()]


@router.get("/explorations/{exploration_id}/entries", response_model=list[ExplorationEntryIn])
async def list_exploration_entries(
    exploration_id: uuid.UUID,
    device: CurrentDevice,
    session: Session,
    ecu: Annotated[int | None, Query(ge=0, le=255)] = None,
) -> list[ExplorationEntry]:
    await get_owned(session, device, Exploration, exploration_id, "Esplorazione non trovata")
    query = (
        select(ExplorationEntry)
        .where(ExplorationEntry.exploration_id == exploration_id)
        .order_by(ExplorationEntry.ecu_address, ExplorationEntry.service, ExplorationEntry.identifier)
    )
    if ecu is not None:
        query = query.where(ExplorationEntry.ecu_address == ecu)
    return list((await session.execute(query)).scalars())
