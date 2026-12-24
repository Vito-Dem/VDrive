"""Lettura della ricevuta PDF di un rifornimento, come quella che si scarica dall'app Enilive."""

import re
from datetime import datetime
from io import BytesIO
from zoneinfo import ZoneInfo

from pypdf import PdfReader

from app.schemas import FuelReceiptOut

# La ricevuta riporta l'ora italiana, senza fuso.
RECEIPT_ZONE = ZoneInfo("Europe/Rome")


class ReceiptError(ValueError):
    """Il messaggio è scritto per chi usa il sito."""


def _value(text: str, label: str) -> str:
    match = re.search(rf"^{label}[ \t]+(\S.*?)\s*$", text, re.MULTILINE)
    if match is None:
        raise ReceiptError("Ricevuta non riconosciuta: serve il PDF di un rifornimento Enilive")
    return match.group(1)


def parse_receipt(text: str) -> FuelReceiptOut:
    outcome = _value(text, "Esito transazione:")
    if outcome.lower() != "transazione completata":
        raise ReceiptError("La ricevuta non è di un rifornimento completato")
    # Il simbolo dell'euro e l'accento possono perdersi nell'estrazione del testo.
    liters = _value(text, r"QUANTIT\S{1,2} EROGATA \(lt\)")
    total = _value(text, r"IMPORTO CARBURANTE \(.*?\)")
    filled_at = _value(text, "DATA TRANSAZIONE")
    try:
        return FuelReceiptOut(
            filled_at=datetime.strptime(filled_at, "%d/%m/%Y %H:%M:%S").replace(tzinfo=RECEIPT_ZONE),
            liters=float(liters.replace(",", ".")),
            total_eur=float(total.replace(",", ".")),
        )
    except ValueError as error:
        raise ReceiptError("La ricevuta contiene valori non validi") from error


def read_receipt(content: bytes) -> FuelReceiptOut:
    try:
        text = PdfReader(BytesIO(content)).pages[0].extract_text()
    # Con un file rovinato pypdf può sollevare quasi qualunque eccezione.
    except Exception as error:
        raise ReceiptError("Il file non è un PDF leggibile") from error
    return parse_receipt(text)
