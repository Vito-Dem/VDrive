from functools import lru_cache

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="VDRIVE_", extra="ignore")

    database_url: str
    jwt_secret: str = Field(min_length=32)
    environment: str = "production"
    access_token_seconds: int = 900
    refresh_token_days: int = 90
    web_session_days: int = 30
    reset_token_seconds: int = 3600
    max_body_bytes: int = 2 * 1024 * 1024
    # Solo dietro Cloudflare: intestazione con l'indirizzo vero del client.
    client_ip_header: str | None = None
    # Indirizzo del sito nel link "password dimenticata". Non si ricava dalla richiesta: con
    # un'intestazione Host falsificata il link porterebbe il token su un altro sito.
    public_url: str = ""
    # Servizio VdMail: senza questi valori la richiesta viene accettata ma l'email non parte.
    vdmail_url: str = ""
    vdmail_client_id: str = ""
    vdmail_client_secret: str = ""


@lru_cache
def get_settings() -> Settings:
    return Settings()
