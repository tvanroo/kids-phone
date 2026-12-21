"""Durable sandbox cancellation intents. One immutable timestamp per paid subscription."""
from contextlib import closing
import sqlite3

from .sandbox import ProviderError


def enqueue(db, subscription, attempt, at):
    with closing(sqlite3.connect(db)) as con, con:
        con.execute("CREATE TABLE IF NOT EXISTS settlements (subscription TEXT PRIMARY KEY, attempt TEXT UNIQUE,"
                    " requested INTEGER, done INTEGER DEFAULT 0)")
        con.execute("INSERT OR IGNORE INTO settlements(subscription,attempt,requested) VALUES(?,?,?)",
                    (subscription,attempt,at))
        if not con.execute("SELECT 1 FROM settlements WHERE subscription=? AND attempt=?",
                           (subscription,attempt)).fetchone():
            raise ValueError("Conflicting payment binding")


def reconcile(db, gateway):
    """Retry only outstanding jobs. The payment adapter also enforces external idempotency."""
    pending = 0
    with closing(sqlite3.connect(db)) as con:
        for subscription,attempt,at in con.execute(
                "SELECT subscription,attempt,requested FROM settlements WHERE done=0").fetchall():
            try:
                gateway.settle(subscription,attempt,at)
            except (ProviderError, OSError, ValueError, KeyError):
                pending += 1
                continue
            with con:
                con.execute("UPDATE settlements SET done=1 WHERE subscription=?",(subscription,))
    return pending
