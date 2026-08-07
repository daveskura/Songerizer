"""
  Dave Skura
  
  File Description:
"""
import sqlite3, sqlite_vec
from sentence_transformers import SentenceTransformer
import os

from dotenv import load_dotenv

load_dotenv()

SQLITE_DB_PATH = os.getenv("SQLITE_DB", "songs.db")


model = SentenceTransformer("all-MiniLM-L6-v2")
conn = sqlite3.connect(SQLITE_DB_PATH)
conn.enable_load_extension(True)
sqlite_vec.load(conn)
conn.enable_load_extension(False)

query = model.encode("campfire song about heading south", normalize_embeddings=True).tolist()
query_bytes = sqlite_vec.serialize_float32(query)

results = conn.execute("""
	SELECT songs.title, songs.artist, song_vectors.distance
	FROM song_vectors
	JOIN songs ON songs.id = song_vectors.song_id
	WHERE embedding MATCH ? AND k = 5
	ORDER BY distance
""", (query_bytes,)).fetchall()

for r in results:
	print(r)