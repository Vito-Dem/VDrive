"""Invio delle email tramite il servizio VdMail (OAuth2 client credentials)."""

import httpx

from app.config import get_settings


class MailError(Exception):
    """Email non inviata: il messaggio non contiene mai il testo dell'email né le credenziali."""


def _check(response: httpx.Response, step: str) -> None:
    if not response.is_success:
        raise MailError(f"VdMail ({step}) ha risposto {response.status_code}")


async def send_mail(to: str, subject: str, html: str, text: str) -> None:
    settings = get_settings()
    if not (settings.vdmail_url and settings.vdmail_client_id and settings.vdmail_client_secret):
        raise MailError("VdMail non configurato: servono indirizzo, client id e client secret")
    try:
        async with httpx.AsyncClient(base_url=settings.vdmail_url, timeout=30) as client:
            # Il token si richiede a ogni invio: le email sono rare e tenerlo in memoria non serve.
            granted = await client.post(
                "/connect/token",
                data={
                    "grant_type": "client_credentials",
                    "client_id": settings.vdmail_client_id,
                    "client_secret": settings.vdmail_client_secret,
                    "scope": "mail.send",
                },
            )
            _check(granted, "token")
            sent = await client.post(
                "/api/send",
                headers={"Authorization": f"Bearer {granted.json()['access_token']}"},
                json={"to": [to], "subject": subject, "html": html, "text": text},
            )
            _check(sent, "invio")
    except (httpx.HTTPError, httpx.InvalidURL, ValueError, KeyError) as error:
        raise MailError(f"VdMail non raggiungibile o risposta non valida ({type(error).__name__})") from error
