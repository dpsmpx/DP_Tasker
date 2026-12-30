"""Private host-side SQLite fixtures for check-android-update.sh."""
from contextlib import closing
from datetime import date
from pathlib import Path
import sqlite3
import sys
import tempfile


PLAN = (
    '{"day":"2032-02-29","blocks":[{"id":"b","start":1320,"end":1800,"locked":true}],'
    '"busy":[[480,540]],"excluded":["a"],"exceptions":["b"],"hours":{"start":360,"end":360,"gap":5}}'
)
PLAN_DAY = (date(2032, 2, 29) - date(1970, 1, 1)).days


def seed(directory):
    # Frozen v3 DDL and identity from the 0.12.38 release, independent of the new Room schema.
    with tempfile.TemporaryDirectory() as work, closing(sqlite3.connect(Path(work) / 'tasker.db')) as db:
        db.executescript("""
            PRAGMA journal_mode=WAL;
            PRAGMA wal_autocheckpoint=0;
            PRAGMA user_version=3;
            CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT);
            INSERT INTO room_master_table VALUES(42,'c9fb6886e34c8bb51a2325e20a83b7cb');
            CREATE TABLE task (
                id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, note TEXT NOT NULL, date TEXT,
                minute INTEGER, reminder INTEGER, repeat TEXT NOT NULL, done INTEGER NOT NULL,
                doneAt INTEGER, createdAt INTEGER NOT NULL, inCalendar INTEGER NOT NULL, eventId INTEGER,
                permanent INTEGER NOT NULL, parentId TEXT, difficulty TEXT NOT NULL, urgency TEXT NOT NULL,
                remindLate INTEGER NOT NULL, remindAfterDays INTEGER, nudged INTEGER,
                archived INTEGER NOT NULL DEFAULT 0, plan TEXT
            );
            CREATE TABLE task_mark (id TEXT NOT NULL PRIMARY KEY, taskId TEXT NOT NULL, at INTEGER NOT NULL,
                seconds INTEGER, planned INTEGER, title TEXT, day TEXT, byDay TEXT);
            CREATE INDEX index_task_mark_taskId ON task_mark(taskId);
            CREATE TABLE goal (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, deadline INTEGER,
                createdAt INTEGER NOT NULL, target INTEGER NOT NULL DEFAULT 0, progress INTEGER NOT NULL DEFAULT 0,
                daily INTEGER NOT NULL DEFAULT 0);
            CREATE TABLE goal_link (taskId TEXT NOT NULL, goalId TEXT NOT NULL, PRIMARY KEY(taskId, goalId));
            CREATE TABLE meter (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, base INTEGER NOT NULL,
                min INTEGER NOT NULL, max INTEGER NOT NULL, low INTEGER NOT NULL, high INTEGER NOT NULL, day INTEGER NOT NULL);
            CREATE TABLE meter_link (taskId TEXT NOT NULL, meterId TEXT NOT NULL, PRIMARY KEY(taskId, meterId));
            CREATE TABLE timer (taskId TEXT NOT NULL, elapsed INTEGER NOT NULL, start INTEGER, boot INTEGER NOT NULL,
                byDay TEXT, id INTEGER NOT NULL PRIMARY KEY);
            CREATE TABLE day_plan (value TEXT NOT NULL, id INTEGER NOT NULL PRIMARY KEY);
            INSERT INTO task VALUES ('a','Отчёт','Сохранить',NULL,NULL,NULL,'',0,NULL,5,0,NULL,0,NULL,'NONE','HIGH',0,NULL,NULL,0,NULL);
            INSERT INTO task VALUES ('b','Дочерняя','',NULL,NULL,NULL,'',0,NULL,7,0,NULL,0,'a','NONE','NONE',0,NULL,NULL,0,NULL);
            INSERT INTO goal VALUES ('g','Работа',NULL,100,10,3,0);
            INSERT INTO goal_link VALUES ('a','g');
            INSERT INTO timer(taskId,elapsed,boot,id) VALUES ('b',5730,2,1);
            PRAGMA wal_checkpoint(TRUNCATE);
            BEGIN;
            UPDATE task SET done=1,doneAt=10000 WHERE id='a';
            INSERT INTO task_mark VALUES ('m','a',10000,60,NULL,NULL,NULL,NULL);
        """)
        db.execute("INSERT INTO day_plan(id,value) VALUES(1,?)", (PLAN,))
        db.execute("UPDATE task SET plan=? WHERE id='b'", (
            '{"minutes":480,"required":true,"windows":[[1320,1800]],"pause":0}',
        ))
        db.commit()
        # A committed WAL frame is not yet reflected in the main file. SHM is recreated by SQLite.
        for name in ('tasker.db', 'tasker.db-wal'):
            data = (Path(work) / name).read_bytes()
            assert data
            (directory / name).write_bytes(data)


def verify(directory):
    with closing(sqlite3.connect(directory / 'private-tasker.db')) as db:
        assert db.execute('PRAGMA integrity_check').fetchall() == [('ok',)]
        assert db.execute('PRAGMA user_version').fetchone() == (5,)
        assert db.execute('SELECT day,value FROM day_plan').fetchall() == [(PLAN_DAY, PLAN)]
        assert db.execute('SELECT id,title,note,parentId,done,completionId FROM task ORDER BY id').fetchall() == [
            ('a', 'Отчёт', 'Сохранить', None, 1, 'm'), ('b', 'Дочерняя', '', 'a', 0, None)]
        assert db.execute('SELECT id,taskId,at,seconds FROM task_mark').fetchall() == [('m', 'a', 10000, 60)]
        assert db.execute('SELECT id,progress FROM goal').fetchall() == [('g', 3)]
        assert db.execute('SELECT taskId,goalId FROM goal_link').fetchall() == [('a', 'g')]
        assert db.execute('SELECT taskId,elapsed FROM timer').fetchall() == [('b', 5730)]
    print('Room 3 → 4 → 5, WAL, dated plan, history, links and paused timer verified.')


if __name__ == '__main__':
    {'seed': seed, 'verify': verify}[sys.argv[1]](Path(sys.argv[2]))
