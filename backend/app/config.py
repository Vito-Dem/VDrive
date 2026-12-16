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
    max_body_bytes: int = 2 * 1024 * 1024
    # Solo dietro Cloudflare: intestazione con l'indirizzo vero del client.
    client_ip_header: str | None = None


@lru_cache
def get_settings() -> Settings:
    return Settings()
