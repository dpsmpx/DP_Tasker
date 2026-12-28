"""Run after :app:kspDebugKotlin or pass release after :app:assembleRelease. Compare SQLite upgrades to fresh Room DDL."""
import re
import sqlite3
import sys
from pathlib import Path

app = Path(__file__).resolve().parents[1] / "app"
database = next((app / 'src/main/kotlin').rglob('Database.kt')).read_text()
variant = sys.argv[1] if len(sys.argv) > 1 else 'debug'
assert variant in ('debug', 'release')
generated = next((app / 'build/generated/ksp' / variant).rglob('TaskDatabase_Impl.kt')).read_text()
fresh = sqlite3.connect(':memory:')
for sql in re.findall(r'connection.execSQL\("(CREATE [^"]+)"\)', generated):
    fresh.execute(sql)


def schema(db):
    result = {}
    for (name,) in db.execute("SELECT name FROM sqlite_master WHERE type='table' AND name != 'room_master_table'"):
        columns = sorted(row[1:] for row in db.execute(f'PRAGMA table_info("{name}")'))
        indexes = sorted(row[1:] for row in db.execute(f'PRAGMA index_list("{name}")') if row[3] != "pk")
        result[name] = (columns, indexes)
    return result


assert len(schema(fresh)) == 8
for version in (1, 2):
    db = sqlite3.connect(':memory:')
    db.executescript("""
        CREATE TABLE task (
            id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, note TEXT NOT NULL,
            date TEXT, minute INTEGER, reminder INTEGER, repeat TEXT NOT NULL, done INTEGER NOT NULL,
            doneAt INTEGER, createdAt INTEGER NOT NULL, inCalendar INTEGER NOT NULL, eventId INTEGER,
            permanent INTEGER NOT NULL, parentId TEXT, difficulty TEXT NOT NULL, urgency TEXT NOT NULL,
            remindLate INTEGER NOT NULL, remindAfterDays INTEGER, nudged INTEGER
        );
        CREATE TABLE task_mark (id TEXT NOT NULL PRIMARY KEY, taskId TEXT NOT NULL, at INTEGER NOT NULL);
        CREATE INDEX index_task_mark_taskId ON task_mark(taskId);
        CREATE TABLE goal (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, deadline INTEGER, createdAt INTEGER NOT NULL);
        CREATE TABLE goal_link (taskId TEXT NOT NULL PRIMARY KEY, goalId TEXT NOT NULL);
        INSERT INTO task VALUES ('a','Отчёт','','2026-01-01',720,NULL,'',0,NULL,5,0,NULL,0,NULL,'NONE','HIGH',0,NULL,NULL);
        INSERT INTO task_mark VALUES ('c','a',10000);
        INSERT INTO goal VALUES ('g','Работа',NULL,100);
        INSERT INTO goal_link VALUES ('a','g');
    """)
    if version == 2:
        db.executescript("""
            ALTER TABLE goal ADD COLUMN target INTEGER NOT NULL DEFAULT 0;
            ALTER TABLE goal ADD COLUMN progress INTEGER NOT NULL DEFAULT 0;
            UPDATE goal SET target=10, progress=3;
        """)
    with db:
        db.execute("BEGIN")
        for step in range(version, 3):
            block = database.split(f'Migration({step}, {step+1}) {{', 1)[1].split('\n}', 1)[0]
            for sql in re.findall(r'db.execSQL\("([^"]+)"\)', block):
                db.execute(sql)
    assert schema(db) == schema(fresh)
    db.execute("INSERT INTO goal_link VALUES ('a','g2')")
    assert db.execute("SELECT date,minute,urgency FROM task").fetchone() == ('2026-01-01',720,'HIGH')
    assert db.execute("SELECT title,archived,plan FROM task").fetchone() == ('Отчёт', 0, None)
    assert db.execute("SELECT id,at,seconds FROM task_mark").fetchone() == ('c', 10000, None)
    assert db.execute("SELECT id,progress,daily FROM goal").fetchone() == ('g', 3 if version == 2 else 0, 0)
    assert db.execute("SELECT * FROM goal_link ORDER BY goalId").fetchall() == [('a','g'), ('a','g2')]
    assert db.execute("PRAGMA integrity_check").fetchone() == ('ok',)
    print(f'SQLite {version} -> 3 matches generated Room schema')
