import sys
from pathlib import Path

SERVER_DIR = Path(__file__).resolve().parents[1]
if str(SERVER_DIR) not in sys.path:
    sys.path.insert(0, str(SERVER_DIR))

import pytest
from fastapi.testclient import TestClient

from jarvis_server.app import create_app
from jarvis_server.config import Settings

TOKEN = "test-token-12345"
API = "/api/v1"


@pytest.fixture
def settings(tmp_path):
    return Settings(token=TOKEN, db_path=tmp_path / "data" / "test.db")


@pytest.fixture
def app(settings):
    return create_app(settings, mail_source=None)


@pytest.fixture
def client(app):
    with TestClient(app) as c:
        yield c


@pytest.fixture
def auth():
    return {"Authorization": f"Bearer {TOKEN}"}


def make_client(tmp_path, mail_source=None, backup_key=None, token=TOKEN):
    """Отдельное приложение в tmp_path; возвращает (client, headers, settings)."""
    settings = Settings(token=token, db_path=tmp_path / "data" / "test.db", backup_key=backup_key)
    app = create_app(settings, mail_source=mail_source)
    client = TestClient(app)
    return client, {"Authorization": f"Bearer {token}"}, settings
