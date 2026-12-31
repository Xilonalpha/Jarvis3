"""SQLite host-side migration/transaction smoke tests using SQL from the Kotlin source."""
import re
import sqlite3
import tempfile
import unittest
from pathlib import Path

SOURCE = (Path(__file__).resolve().parents[1] /
          "app/src/main/java/com/xilon/jarvis/LocalVectorStore.kt").read_text()
DDL = re.findall(r'"""\s*(CREATE (?:VIRTUAL )?TABLE .*?)\s*""".trimIndent\(\)', SOURCE, re.S)
MIGRATION = re.search(r'db.execSQL\("(ALTER TABLE rag_chunks.*?)"\)', SOURCE).group(1)
PENDING = next(sql for sql in DDL if "CREATE TABLE IF NOT EXISTS rag_pending" in sql)
FRESH = [sql for sql in DDL[:4]]


def schema(db, legacy=False):
    for sql in FRESH:
        if legacy:
            sql = re.sub(r"\s*embedder_id TEXT NOT NULL DEFAULT 'legacy:unknown',", "", sql)
        db.execute(sql)
    if not legacy:
        db.execute(PENDING)
    db.execute("PRAGMA foreign_keys=ON")


def insert_chunk(db, doc_id, identity=None):
    db.execute("INSERT INTO rag_documents VALUES (?, 'title', 'note', 1, 1, 1)", (doc_id,))
    sql = ("INSERT INTO rag_chunks(doc_id,chunk_index,source_title,category,content,"
           "normalized_content,embedding,created_at")
    values = (doc_id, 0, "title", "note", "hello world", "hello world", b"\x00"*1024, 1)
    if identity is not None:
        sql += ",embedder_id"
        values += (identity,)
    row = db.execute(sql + ") VALUES (" + ",".join("?" for _ in values) + ")", values)
    db.execute("INSERT INTO rag_chunks_fts VALUES (?, 'title', 'hello world')", (row.lastrowid,))


class RagSchemaTests(unittest.TestCase):
    def test_migration_preserves_text_and_fts(self):
        with sqlite3.connect(":memory:") as db:
            schema(db, legacy=True)
            insert_chunk(db, "old")
            db.execute(MIGRATION)
            db.execute(PENDING)
            self.assertEqual(db.execute("SELECT embedder_id, content FROM rag_chunks").fetchone(),
                             ("legacy:unknown", "hello world"))
            self.assertEqual(db.execute("SELECT COUNT(*) FROM rag_chunks_fts WHERE rag_chunks_fts MATCH 'hello'").fetchone()[0], 1)

    def test_restart_and_atomic_ack(self):
        with tempfile.TemporaryDirectory() as folder:
            filename = str(Path(folder) / "rag.db")
            with sqlite3.connect(filename) as db:
                schema(db)
                db.execute("INSERT INTO rag_pending VALUES ('job','title','conversation','hello world',1)")
            with sqlite3.connect(filename) as db:
                self.assertEqual(db.execute("SELECT count(*) FROM rag_pending").fetchone()[0], 1)
                db.execute("BEGIN")
                insert_chunk(db, "job", "hash:v1:d256")
                db.execute("DELETE FROM rag_pending WHERE doc_id='job'")
                db.rollback()
                self.assertEqual(db.execute("SELECT count(*) FROM rag_pending").fetchone()[0], 1)
                self.assertEqual(db.execute("SELECT count(*) FROM rag_chunks").fetchone()[0], 0)
                with db:
                    insert_chunk(db, "job", "hash:v1:d256")
                    db.execute("DELETE FROM rag_pending WHERE doc_id='job'")
                self.assertEqual(db.execute("SELECT count(*) FROM rag_pending").fetchone()[0], 0)
                self.assertEqual(db.execute("SELECT count(*) FROM rag_chunks").fetchone()[0], 1)

    def test_same_size_distinct_identity_selected_for_migration(self):
        with sqlite3.connect(":memory:") as db:
            schema(db)
            insert_chunk(db, "a", "onnx:model-a:d256")
            insert_chunk(db, "b", "onnx:model-b:d256")
            insert_chunk(db, "c", "hash:v1:d256")
            rows = db.execute("SELECT doc_id FROM rag_chunks WHERE embedder_id != ? OR length(embedding) != ? ORDER BY id",
                              ("onnx:model-a:d256", 1024)).fetchall()
            self.assertEqual(rows, [("b",), ("c",)])


if __name__ == "__main__":
    unittest.main()
