import re
import uuid
from datetime import date
from typing import Annotated, Literal

from pydantic import AfterValidator, AwareDatetime, BaseModel, ConfigDict, Field, model_validator

from app.passwords import MAX_EMAIL, MAX_PASSWORD, MIN_PASSWORD, normalize_username, valid_email


class ApiModel(BaseModel):
    model_config = ConfigDict(extra="forbid", allow_inf_nan=False)


def _valid_email(value: str) -> str:
    email = normalize_username(value)
    if not valid_email(email):
        raise ValueError("Email non valida")
    return email


NewEmail = Annotated[str, Field(max_length=MAX_EMAIL), AfterValidator(_valid_email)]
NewPassword = Annotated[str, Field(min_length=MIN_PASSWORD, max_length=MAX_PASSWORD)]


class LoginRequest(ApiModel):
    # Email, oppure il vecchio nome utente. Il campo si chiama così per le app già installate.
    username: str = Field(min_length=1, max_length=MAX_EMAIL)
    password: str = Field(min_length=1, max_length=MAX_PASSWORD)
    device_name: str = Field(default="Browser", min_length=1, max_length=80)


class WebSessionOut(ApiModel):
    username: str
    is_admin: bool
    device_name: str
    created_at: AwareDatetime


class DeviceOut(ApiModel):
    model_config = ConfigDict(from_attributes=True, extra="forbid")

    id: uuid.UUID
    name: str
    created_at: AwareDatetime
    last_seen_at: AwareDatetime | None
    current: bool = False


class UserOut(ApiModel):
    id: uuid.UUID
    username: str
    is_admin: bool
    created_at: AwareDatetime
    disabled: bool
    devices: list[DeviceOut]


class UserCreate(ApiModel):
    username: NewEmail
    password: NewPassword
    is_admin: bool = False


class PasswordReset(ApiModel):
    password: NewPassword


class PasswordChange(ApiModel):
    current_password: str = Field(min_length=1, max_length=MAX_PASSWORD)
    new_password: NewPassword


class PasswordForgot(ApiModel):
    email: str = Field(min_length=1, max_length=MAX_EMAIL)


class PasswordRecovery(ApiModel):
    token: str = Field(min_length=1, max_length=1000)
    password: NewPassword


class EmailChange(ApiModel):
    current_password: str = Field(min_length=1, max_length=MAX_PASSWORD)
    email: NewEmail


class UserStatus(ApiModel):
    disabled: bool


class RefreshRequest(ApiModel):
    refresh_token: str = Field(min_length=32, max_length=128)


class TokenResponse(ApiModel):
    access_token: str
    refresh_token: str
    expires_in: int
    token_type: Literal["bearer"] = "bearer"
    user_id: uuid.UUID
    username: str


class TripCreate(ApiModel):
    id: uuid.UUID
    started_at: AwareDatetime


class SampleIn(ApiModel):
    seq: int = Field(ge=0, le=2_000_000)
    ts: AwareDatetime
    lat: float | None = Field(default=None, ge=-90, le=90)
    lon: float | None = Field(default=None, ge=-180, le=180)
    accuracy_m: float | None = Field(default=None, ge=0, le=100_000)
    altitude_m: float | None = Field(default=None, ge=-1_000, le=10_000)
    gps_speed_kmh: float | None = Field(default=None, ge=0, le=400)
    obd_speed_kmh: float | None = Field(default=None, ge=0, le=300)
    rpm: float | None = Field(default=None, ge=0, le=16_384)
    coolant_c: float | None = Field(default=None, ge=-40, le=215)
    load_pct: float | None = Field(default=None, ge=0, le=100)
    maf_gs: float | None = Field(default=None, ge=0, le=656)
    map_kpa: float | None = Field(default=None, ge=0, le=255)
    fuel_lph: float | None = Field(default=None, ge=0, le=3_277)
    voltage_v: float | None = Field(default=None, ge=0, le=36)


class SampleBatch(ApiModel):
    samples: list[SampleIn] = Field(min_length=1, max_length=2_000)


class BatchResult(ApiModel):
    received: int
    stored: int


class TripFinish(ApiModel):
    ended_at: AwareDatetime


class StatsOut(ApiModel):
    model_config = ConfigDict(from_attributes=True, extra="forbid")

    distance_km: float
    duration_s: int
    average_kmh: float
    max_kmh: float
    idle_pct: float
    fuel_l: float | None
    fuel_estimated: bool


class TripOut(ApiModel):
    id: uuid.UUID
    started_at: AwareDatetime
    ended_at: AwareDatetime | None
    stats: StatsOut | None


def _valid_dtc(value: str) -> str:
    code = value.upper()
    if not re.fullmatch(r"[PCBU][0-9A-F]{4}", code):
        raise ValueError("Codice errore non valido")
    return code


DtcCode = Annotated[str, Field(min_length=5, max_length=5), AfterValidator(_valid_dtc)]


class DtcEventIn(ApiModel):
    id: uuid.UUID
    code: DtcCode
    state: Literal["stored", "pending", "permanent"]
    observed_at: AwareDatetime
    trip_id: uuid.UUID | None = None


class DtcEventOut(DtcEventIn):
    model_config = ConfigDict(from_attributes=True, extra="forbid")


def _derived(value: float, digits: int, limit: float) -> float | None:
    """Fuori dai limiti resta vuoto: un valore calcolato non deve far rifiutare il rifornimento."""
    rounded = round(value, digits)
    return rounded if 0 < rounded <= limit else None


class FuelLogValues(ApiModel):
    """Serve solo la data. Con due tra litri, prezzo e spesa il terzo si calcola."""

    filled_at: AwareDatetime
    liters: float | None = Field(default=None, gt=0, le=200)
    price_eur_l: float | None = Field(default=None, gt=0, le=10)
    total_eur: float | None = Field(default=None, ge=0, le=1_000)
    odometer_km: int | None = Field(default=None, ge=0, le=2_000_000)
    full_tank: bool = True

    @model_validator(mode="after")
    def complete_amounts(self) -> "FuelLogValues":
        if self.total_eur is None and self.liters and self.price_eur_l:
            self.total_eur = _derived(self.liters * self.price_eur_l, 2, 1_000)
        elif self.price_eur_l is None and self.liters and self.total_eur:
            self.price_eur_l = _derived(self.total_eur / self.liters, 3, 10)
        elif self.liters is None and self.price_eur_l and self.total_eur:
            self.liters = _derived(self.total_eur / self.price_eur_l, 2, 200)
        return self


class FuelLogIn(FuelLogValues):
    id: uuid.UUID


class FuelReceiptOut(FuelLogValues):
    """Dati letti da una ricevuta. Chilometri e pieno non ci sono: restano da indicare."""

    odometer_km: None = Field(default=None, exclude=True)
    full_tank: None = Field(default=None, exclude=True)


class FuelLogOut(ApiModel):
    model_config = ConfigDict(from_attributes=True, extra="forbid")

    id: uuid.UUID
    filled_at: AwareDatetime
    liters: float | None
    price_eur_l: float | None
    total_eur: float | None
    odometer_km: int | None
    full_tank: bool


class StatsSummary(ApiModel):
    trips: int
    distance_km: float
    duration_s: int
    average_kmh: float
    max_kmh: float
    idle_pct: float
    trip_fuel_l: float | None
    trip_fuel_estimated: bool
    trip_liters_per_100km: float | None
    real_liters_per_100km: float | None
    calibration_factor: float | None


class SeriesPoint(ApiModel):
    period: date
    trips: int
    distance_km: float
    duration_s: int
    max_kmh: float
    average_kmh: float
    fuel_l: float | None
    liters_per_100km: float | None


class StretchOut(ApiModel):
    """Da un pieno al successivo. Con `issue` litri messi e stimati non sono confrontabili."""

    model_config = ConfigDict(from_attributes=True, extra="forbid")

    start: AwareDatetime
    end: AwareDatetime
    trips: int
    distance_km: float
    liters: float | None
    total_eur: float | None
    estimated_l: float | None
    issue: Literal["liters", "trips", "estimate"] | None


class ConsumptionOut(ApiModel):
    """I totali considerano solo i tratti confrontabili."""

    stretches: list[StretchOut]
    real_liters_per_100km: float | None
    trip_liters_per_100km: float | None
    calibration_factor: float | None


class DistributionBand(ApiModel):
    label: str
    samples: int


class DrivingSlot(ApiModel):
    weekday: int = Field(ge=1, le=7)
    hour: int = Field(ge=0, le=23)
    trips: int
    distance_km: float


class DistributionOut(ApiModel):
    speed: list[DistributionBand]
    rpm: list[DistributionBand]
    slots: list[DrivingSlot]


class TripSamplePoint(ApiModel):
    ts: AwareDatetime
    speed_kmh: float | None
    rpm: float | None
    coolant_c: float | None
    load_pct: float | None
    voltage_v: float | None
    fuel_lph: float | None
    altitude_m: float | None


FaultCode = Annotated[str, Field(pattern=r"^[PCBU][0-9A-F]{4}$")]
Protocol = Literal["UDS", "KWP"]


class EcuFaultIn(ApiModel):
    code: FaultCode
    failure_type: int | None = Field(default=None, ge=0, le=255)
    status: int = Field(ge=0, le=255)


class EcuReportIn(ApiModel):
    address: int = Field(ge=0, le=255)
    name: str = Field(min_length=1, max_length=80)
    protocol: Protocol | None = None
    part_number: str | None = Field(default=None, max_length=40)
    software: str | None = Field(default=None, max_length=40)
    error: str | None = Field(default=None, max_length=200)
    faults: list[EcuFaultIn] = Field(default_factory=list, max_length=255)
    # Bus della centralina: principale (pin 6 e 14) o CAN lento di carrozzeria (pin 1 e 9).
    bus: Literal["main", "body"] = "main"


class DiagnosticScanIn(ApiModel):
    id: uuid.UUID
    started_at: AwareDatetime
    finished_at: AwareDatetime
    voltage_v: float | None = Field(default=None, ge=0, le=36)
    ecus: list[EcuReportIn] = Field(max_length=256)

    @model_validator(mode="after")
    def _finished_after_start(self) -> "DiagnosticScanIn":
        if self.finished_at < self.started_at:
            raise ValueError("La scansione finisce prima di iniziare")
        return self


class DiagnosticScanOut(DiagnosticScanIn):
    model_config = ConfigDict(from_attributes=True, extra="forbid")


class ClearEventIn(ApiModel):
    id: uuid.UUID
    at: AwareDatetime
    ecu_address: int = Field(ge=0, le=255)
    ecu_name: str = Field(min_length=1, max_length=80)
    protocol: Protocol | None = None
    success: bool
    message: str = Field(min_length=1, max_length=200)
    before: list[EcuFaultIn] = Field(max_length=255)
    after: list[EcuFaultIn] | None = Field(default=None, max_length=255)


class ClearEventOut(ClearEventIn):
    model_config = ConfigDict(from_attributes=True, extra="forbid")


class ExplorationIn(ApiModel):
    kind: Literal["rapida", "completa"]
    ecu_address: int | None = Field(default=None, ge=0, le=255)
    started_at: AwareDatetime
    finished_at: AwareDatetime | None = None
    next_identifier: int | None = Field(default=None, ge=0, le=0x10000)
    voltage_v: float | None = Field(default=None, ge=0, le=36)
    message: str | None = Field(default=None, max_length=200)


class ExplorationOut(ExplorationIn):
    model_config = ConfigDict(from_attributes=True, extra="forbid")

    id: uuid.UUID
    entries: int = 0


class ExplorationEntryIn(ApiModel):
    model_config = ConfigDict(from_attributes=True, extra="forbid")

    ecu_address: int = Field(ge=0, le=255)
    # Solo servizi di lettura: OBD 01, 02, 06, 09, KWP2000 1A e 21, UDS 22.
    service: Literal[0x01, 0x02, 0x06, 0x09, 0x1A, 0x21, 0x22]
    identifier: int = Field(ge=0, le=0xFFFF)
    # Il nome lo decide l'app, così sito e telefono mostrano le stesse descrizioni.
    name: str = Field(min_length=1, max_length=100)
    raw: str = Field(max_length=1024, pattern=r"^(?:[0-9A-F]{2})*$")
    decoded: str | None = Field(default=None, max_length=300)


class ExplorationEntryBatch(ApiModel):
    entries: list[ExplorationEntryIn] = Field(min_length=1, max_length=1000)


class DeleteDataRequest(ApiModel):
    confirm: Literal["CANCELLA TUTTO"]
