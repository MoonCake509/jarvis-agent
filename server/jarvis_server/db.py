"""Подключение к SQLite и инициализация схемы."""

import sqlite3
from pathlib import Path

from .schema import DDL


def connect(db_path) -> sqlite3.Connection:
    conn = sqlite3.connect(str(db_path), timeout=15.0, check_same_thread=False)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA busy_timeout = 15000")
    conn.execute("PRAGMA foreign_keys = ON")
    return conn


def init_db(db_path) -> None:
    Path(db_path).parent.mkdir(parents=True, exist_ok=True)
    conn = connect(db_path)
    try:
        conn.executescript(DDL)
        conn.execute("INSERT OR IGNORE INTO profile (id) VALUES (1)")
        conn.commit()
    finally:
        conn.close()
