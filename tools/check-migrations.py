"""Run after :app:kspDebugKotlin or pass release after :app:assembleRelease. Compare SQLite upgrades to fresh Room DDL."""
from datetime import date
import json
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
EPOCH = date(1970, 1, 1)
PLAN = '{"day":"2032-02-29","blocks":[{"id":"a","start":1320,"end":1800,"locked":true}],"busy":[[480,540]]}'
PLAN_DAY = (date(2032, 2, 29) - EPOCH).days


def migrate(db, step):
    block = database.split(f'Migration({step}, {step+1}) {{', 1)[1].split('\n}', 1)[0]
    for sql in re.findall(r'db.execSQL\("([^"]+)"', block):
        if step == 4 and sql.startswith('INSERT INTO day_plan'):
            # Mirror Kotlin Schedule.decode's date extraction here. The Android emulator
            # test exercises that code itself, including the outstanding WAL transaction.
            for (value,) in db.execute('SELECT value FROM single_day_plan'):
                day = (date.fromisoformat(json.loads(value)['day']) - EPOCH).days
                db.execute(sql, (day, value))
        else:
            db.execute(sql)


for version in (1, 2, 3, 4):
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
    if version >= 2:
        db.executescript("""
            ALTER TABLE goal ADD COLUMN target INTEGER NOT NULL DEFAULT 0;
            ALTER TABLE goal ADD COLUMN progress INTEGER NOT NULL DEFAULT 0;
            UPDATE goal SET target=10, progress=3;
        """)
    if version >= 3:
        migrate(db, 2)
        db.executescript("""
            INSERT INTO timer(taskId,elapsed,boot,id) VALUES ('a',5730,2,1);
            INSERT INTO task_mark VALUES ('d','a',10000,60,NULL,NULL,NULL,NULL);
        """)
        db.execute("INSERT INTO day_plan(id, value) VALUES (1, ?)", (PLAN,))
    db.execute("UPDATE task SET done=1, doneAt=10000")
    if version == 4:
        migrate(db, 3)
        db.execute("UPDATE task SET revision='live',completionId='c'")
    db.commit()
    with db:
        db.execute("BEGIN")
        for step in range(version, 5):
            migrate(db, step)
    expected = {3: (None, ''), 4: ('c', 'live')}.get(version, ('c', ''))
    assert db.execute("SELECT completionId,revision FROM task").fetchone() == expected
    assert db.execute("SELECT day,value FROM day_plan").fetchall() == ([(PLAN_DAY, PLAN)] if version >= 3 else [])
    if version >= 3:
        assert db.execute("SELECT elapsed FROM timer").fetchone() == (5730,)
        assert db.execute("SELECT COUNT(*) FROM task_mark").fetchone() == (2,)
    assert schema(db) == schema(fresh)
    db.execute("INSERT INTO goal_link VALUES ('a','g2')")
    assert db.execute("SELECT date,minute,urgency FROM task").fetchone() == ('2026-01-01',720,'HIGH')
    assert db.execute("SELECT title,archived,plan FROM task").fetchone() == ('Отчёт', 0, None)
    assert db.execute("SELECT id,at,seconds FROM task_mark").fetchone() == ('c', 10000, None)
    assert db.execute("SELECT id,progress,daily FROM goal").fetchone() == ('g', 3 if version >= 2 else 0, 0)
    assert db.execute("SELECT * FROM goal_link ORDER BY goalId").fetchall() == [('a','g'), ('a','g2')]
    assert db.execute("PRAGMA integrity_check").fetchone() == ('ok',)
    update = re.search(r'@Query\("(UPDATE goal SET progress[^"]+)"\)', database)[1]
    db.execute("UPDATE goal SET title='Новое имя',target=20,progress=0")
    for delta in [-1] + [1] * 10:
        db.execute(update, dict(id="g", delta=delta))
    assert db.execute("SELECT title,progress FROM goal").fetchone() == ('Новое имя',10)
    # Exercise sparse dates, both page boundaries and deletion isolated to a single date.
    db.execute("INSERT OR REPLACE INTO day_plan VALUES (?,?)", (PLAN_DAY, PLAN))
    days = [-1, 0] + list(range(1, 300)) + [PLAN_DAY - 1, PLAN_DAY + 1, (date(9000, 12, 31) - EPOCH).days]
    db.executemany("INSERT INTO day_plan(day,value) VALUES (?,?)", [(day, str(day)) for day in days])
    db.execute("UPDATE day_plan SET value='changed' WHERE day=?", (PLAN_DAY + 1,))
    window = re.search(r'@Query\("(SELECT \* FROM day_plan WHERE day BETWEEN[^"]+)"\)', database)[1]
    result = db.execute(window, dict(first=PLAN_DAY - 1, last=PLAN_DAY + 1)).fetchall()
    assert result == [(PLAN_DAY - 1, str(PLAN_DAY - 1)), (PLAN_DAY, PLAN), (PLAN_DAY + 1, 'changed')]
    db.execute("DELETE FROM day_plan WHERE day=?", (PLAN_DAY,))
    page = re.search(r'@Query\("(SELECT \* FROM day_plan WHERE day >=[^"]+)"\)', database)[1]
    seen = []
    first = -1
    while rows := db.execute(page, dict(first=first, limit=128)).fetchall():
        seen.extend(row[0] for row in rows)
        first = rows[-1][0] + 1
    assert seen == days
    print(f'SQLite {version} -> 5 matches generated Room schema, sparse dates and paging OK')
