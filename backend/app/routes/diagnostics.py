from typing import Annotated

from fastapi import APIRouter, Query
from sqlalchemy import select
from sqlalchemy.dialects.postgresql import insert

from app.deps import CurrentDevice, Session
from app.models import AuditLog, ClearEvent, DiagnosticScan
from app.schemas import ClearEventIn, ClearEventOut, DiagnosticScanIn, DiagnosticScanOut

# Il server conserva soltanto: scansioni e cancellazioni avvengono sul telefono, collegato all'auto.
router = APIRouter(prefix="/v1/diagnostics", tags=["diagnostics"])


@router.post("/scans", response_model=DiagnosticScanOut)
async def add_scan(body: DiagnosticScanIn, device: CurrentDevice, session: Session) -> DiagnosticScan:
    values = body.model_dump(mode="json", exclude={"id", "started_at", "finished_at"})
    await session.execute(
        insert(DiagnosticScan)
        .values(id=body.id, device_id=device.id, started_at=body.started_at, finished_at=body.finished_at, **values)
        .on_conflict_do_nothing()
    )
    await session.commit()
    return await session.get_one(DiagnosticScan, body.id)


@router.get("/scans", response_model=list[DiagnosticScanOut])
async def list_scans(
    device: CurrentDevice,
    session: Session,
    limit: Annotated[int, Query(ge=1, le=100)] = 20,
) -> list[DiagnosticScan]:
    query = select(DiagnosticScan).order_by(DiagnosticScan.started_at.desc()).limit(limit)
    return list((await session.execute(query)).scalars())


@router.post("/clears", response_model=ClearEventOut)
async def add_clear(body: ClearEventIn, device: CurrentDevice, session: Session) -> ClearEvent:
    values = body.model_dump(mode="json", exclude={"id", "at"})
    result = await session.execute(
        insert(ClearEvent)
        .values(id=body.id, device_id=device.id, at=body.at, **values)
        .on_conflict_do_nothing()
        .returning(ClearEvent.id)
    )
    if result.first() is not None:
        session.add(AuditLog(action="dtc_clear_success" if body.success else "dtc_clear_failed", device_id=device.id))
    await session.commit()
    return await session.get_one(ClearEvent, body.id)


@router.get("/clears", response_model=list[ClearEventOut])
async def list_clears(
    device: CurrentDevice,
    session: Session,
    limit: Annotated[int, Query(ge=1, le=500)] = 100,
) -> list[ClearEvent]:
    query = select(ClearEvent).order_by(ClearEvent.at.desc()).limit(limit)
    return list((await session.execute(query)).scalars())
