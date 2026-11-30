CREATE TABLE IF NOT EXISTS diary(id TEXT PRIMARY KEY,payload TEXT NOT NULL,version INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS entity_versions(couple_id TEXT NOT NULL,entity_type TEXT NOT NULL,entity_id TEXT NOT NULL,revision INTEGER NOT NULL,updated_at INTEGER NOT NULL,PRIMARY KEY(couple_id,entity_type,entity_id));
CREATE TABLE IF NOT EXISTS entity_history(history_id TEXT PRIMARY KEY,couple_id TEXT NOT NULL,entity_type TEXT NOT NULL,entity_id TEXT NOT NULL,from_revision INTEGER,to_revision INTEGER NOT NULL,actor_role TEXT NOT NULL,operation_id TEXT NOT NULL,changed_at INTEGER NOT NULL,snapshot_json TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS tombstones(couple_id TEXT NOT NULL,entity_type TEXT NOT NULL,entity_id TEXT NOT NULL,owner_role TEXT NOT NULL,deleted_revision INTEGER NOT NULL,deleted_at INTEGER NOT NULL,actor_role TEXT NOT NULL,restored_revision INTEGER,PRIMARY KEY(couple_id,entity_type,entity_id));
CREATE TABLE IF NOT EXISTS notifications(id TEXT PRIMARY KEY,event_key TEXT UNIQUE NOT NULL,recipient_role TEXT NOT NULL,actor_role TEXT NOT NULL,type TEXT NOT NULL,entity_type TEXT NOT NULL,entity_id TEXT NOT NULL,parent_entity_id TEXT,preview TEXT,created_at INTEGER NOT NULL,read_at INTEGER,metadata TEXT,revision INTEGER NOT NULL,group_started_at INTEGER);
CREATE TABLE IF NOT EXISTS credentials(role TEXT PRIMARY KEY,password_hash TEXT NOT NULL,kdf_params TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS devices(device_id TEXT PRIMARY KEY,role TEXT NOT NULL,credential_hash TEXT NOT NULL,status TEXT NOT NULL,created_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS device_sessions(session_id TEXT PRIMARY KEY,role TEXT NOT NULL,device_id TEXT NOT NULL REFERENCES devices(device_id),token_hash TEXT NOT NULL UNIQUE,session_generation INTEGER NOT NULL,dataset_epoch TEXT NOT NULL,auth_generation TEXT NOT NULL,revoked_at INTEGER,expires_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS login_attempts(key TEXT PRIMARY KEY,count INTEGER NOT NULL,until INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS operation_receipts(role TEXT NOT NULL,device_id TEXT NOT NULL,dataset_epoch TEXT NOT NULL,operation_id TEXT NOT NULL,request_hash TEXT NOT NULL,status_code INTEGER NOT NULL,result_json TEXT NOT NULL,entity_type TEXT NOT NULL,entity_id TEXT NOT NULL,committed_revision INTEGER NOT NULL,committed_at INTEGER NOT NULL,PRIMARY KEY(role,device_id,dataset_epoch,operation_id));
CREATE TABLE IF NOT EXISTS change_log(seq INTEGER PRIMARY KEY AUTOINCREMENT,entity_type TEXT NOT NULL,entity_id TEXT NOT NULL,revision INTEGER NOT NULL,operation_id TEXT NOT NULL,event_type TEXT NOT NULL,at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS dataset_meta(root_id TEXT PRIMARY KEY,schema_version INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS media_assets(asset_id TEXT PRIMARY KEY,owner_role TEXT NOT NULL,relative_key TEXT NOT NULL UNIQUE,bytes INTEGER NOT NULL,sha256 TEXT NOT NULL,mime TEXT NOT NULL,width INTEGER,height INTEGER,origin_kind TEXT NOT NULL,source_sha256 TEXT NOT NULL,source_verified INTEGER NOT NULL,state TEXT NOT NULL,created_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS media_variants(asset_id TEXT NOT NULL REFERENCES media_assets(asset_id),variant TEXT NOT NULL,generator_version TEXT NOT NULL,relative_key TEXT NOT NULL,bytes INTEGER NOT NULL,sha256 TEXT NOT NULL,width INTEGER NOT NULL,height INTEGER NOT NULL,state TEXT NOT NULL,PRIMARY KEY(asset_id,variant));
CREATE TABLE IF NOT EXISTS media_links(link_id TEXT PRIMARY KEY,couple_id TEXT NOT NULL,owner_type TEXT NOT NULL,owner_id TEXT NOT NULL,asset_id TEXT NOT NULL REFERENCES media_assets(asset_id),sort_order INTEGER NOT NULL,revision INTEGER NOT NULL,deleted_at INTEGER);
CREATE TABLE IF NOT EXISTS upload_intents(upload_id TEXT PRIMARY KEY,asset_id TEXT NOT NULL UNIQUE REFERENCES media_assets(asset_id),owner_role TEXT NOT NULL,device_id TEXT NOT NULL,dataset_epoch TEXT NOT NULL,expected_sha256 TEXT NOT NULL,expected_bytes INTEGER NOT NULL,temp_path TEXT NOT NULL,state TEXT NOT NULL,lease_until INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS history_media(history_id TEXT NOT NULL REFERENCES entity_history(history_id),asset_id TEXT NOT NULL REFERENCES media_assets(asset_id),PRIMARY KEY(history_id,asset_id));
CREATE TABLE IF NOT EXISTS backup_runtime(backup_id TEXT PRIMARY KEY,state TEXT NOT NULL,lease_until INTEGER,pins_json TEXT,error_code TEXT);


CREATE TABLE IF NOT EXISTS entry_moods(id TEXT PRIMARY KEY,label TEXT NOT NULL,enabled INTEGER NOT NULL CHECK(enabled IN (0,1)),sort_order INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS stickers(id TEXT PRIMARY KEY,label TEXT NOT NULL,asset_id TEXT NOT NULL REFERENCES media_assets(asset_id),enabled INTEGER NOT NULL CHECK(enabled IN (0,1)),state TEXT NOT NULL,sort_order INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS entry_mood_assignments(entry_id TEXT PRIMARY KEY,mood_id TEXT NOT NULL REFERENCES entry_moods(id));
CREATE TABLE IF NOT EXISTS entry_orders(entry_id TEXT PRIMARY KEY,order_revision INTEGER NOT NULL CHECK(order_revision>=1));
CREATE TABLE IF NOT EXISTS entry_photos(attachment_id TEXT PRIMARY KEY,entry_id TEXT NOT NULL,asset_id TEXT NOT NULL REFERENCES media_assets(asset_id),uploader_role TEXT NOT NULL,origin_kind TEXT NOT NULL,sort_order INTEGER NOT NULL CHECK(sort_order>=0 AND sort_order<9),revision INTEGER NOT NULL CHECK(revision>=1),state TEXT NOT NULL CHECK(state IN ('attached','detached')),created_at INTEGER NOT NULL,updated_at INTEGER NOT NULL,deleted_at INTEGER);
CREATE UNIQUE INDEX IF NOT EXISTS entry_photos_active_position ON entry_photos(entry_id,sort_order) WHERE deleted_at IS NULL;

CREATE TABLE IF NOT EXISTS profiles(role TEXT PRIMARY KEY CHECK(role IN ('peng','ping')),name TEXT NOT NULL,avatar_asset_id TEXT REFERENCES media_assets(asset_id),revision INTEGER NOT NULL CHECK(revision>=1),updated_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS relationship_settings(id TEXT PRIMARY KEY CHECK(id='couple-lab'),start_date TEXT NOT NULL,revision INTEGER NOT NULL CHECK(revision>=1),updated_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS events(id TEXT PRIMARY KEY,payload_json TEXT NOT NULL,revision INTEGER NOT NULL CHECK(revision>=1),deleted_at INTEGER,updated_at INTEGER NOT NULL);

CREATE TABLE IF NOT EXISTS wishes(id TEXT PRIMARY KEY,payload_json TEXT NOT NULL,revision INTEGER NOT NULL CHECK(revision>=1),deleted_at INTEGER,updated_at INTEGER NOT NULL);

CREATE TABLE IF NOT EXISTS small_notes(id TEXT PRIMARY KEY,payload_json TEXT NOT NULL,revision INTEGER NOT NULL CHECK(revision>=1),deleted_at INTEGER,updated_at INTEGER NOT NULL);

CREATE TABLE IF NOT EXISTS daily_moods(id TEXT PRIMARY KEY,role TEXT NOT NULL CHECK(role IN ('peng','ping')),date TEXT NOT NULL,payload_json TEXT NOT NULL,revision INTEGER NOT NULL CHECK(revision>=1),deleted_at INTEGER,updated_at INTEGER NOT NULL,UNIQUE(role,date));
CREATE TABLE IF NOT EXISTS couple_questions(id TEXT PRIMARY KEY,text TEXT NOT NULL,enabled INTEGER NOT NULL CHECK(enabled IN (0,1)),sort_order INTEGER NOT NULL,created_at TEXT,updated_at TEXT,metadata_json TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS question_cycles(id INTEGER PRIMARY KEY,started_at TEXT,metadata_json TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS daily_question_assignments(id TEXT PRIMARY KEY,date TEXT NOT NULL UNIQUE,question_id TEXT NOT NULL REFERENCES couple_questions(id),cycle_id INTEGER NOT NULL REFERENCES question_cycles(id),question_snapshot TEXT NOT NULL,source TEXT NOT NULL,created_at TEXT,metadata_json TEXT NOT NULL,answers_revision INTEGER NOT NULL CHECK(answers_revision>=1));
CREATE TABLE IF NOT EXISTS question_answers(id TEXT PRIMARY KEY,assignment_id TEXT NOT NULL REFERENCES daily_question_assignments(id),answer_index INTEGER NOT NULL CHECK(answer_index IN (0,1)),text TEXT NOT NULL,revision INTEGER NOT NULL CHECK(revision>=1),created_at TEXT,updated_at TEXT,metadata_json TEXT NOT NULL,UNIQUE(assignment_id,answer_index));
CREATE TABLE IF NOT EXISTS question_batches(id TEXT PRIMARY KEY,payload_json TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS question_catalog_meta(id TEXT PRIMARY KEY CHECK(id='catalog'),revision INTEGER NOT NULL CHECK(revision>=1));

CREATE TABLE IF NOT EXISTS entry_comments(id TEXT PRIMARY KEY,entry_id TEXT NOT NULL,payload_json TEXT NOT NULL,source_json TEXT NOT NULL,revision INTEGER NOT NULL CHECK(revision>=1),deleted_at INTEGER,updated_at INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS entry_comments_parent ON entry_comments(entry_id);
CREATE TABLE IF NOT EXISTS entry_comment_history(history_id TEXT PRIMARY KEY,comment_id TEXT NOT NULL REFERENCES entry_comments(id),from_revision INTEGER NOT NULL,to_revision INTEGER NOT NULL,actor_role TEXT NOT NULL,operation_id TEXT NOT NULL,changed_at INTEGER NOT NULL,snapshot_json TEXT NOT NULL,UNIQUE(comment_id,to_revision));

CREATE INDEX IF NOT EXISTS notifications_recipient_page ON notifications(recipient_role,created_at DESC,id DESC);
CREATE TABLE IF NOT EXISTS read_receipts(id TEXT PRIMARY KEY,content_type TEXT NOT NULL CHECK(content_type IN ('small_note','entry_comment')),content_id TEXT NOT NULL,reader_role TEXT NOT NULL CHECK(reader_role IN ('peng','ping')),read_at INTEGER NOT NULL,content_revision INTEGER,source_json TEXT NOT NULL,UNIQUE(content_type,content_id,reader_role));

CREATE TABLE IF NOT EXISTS suggestions(id TEXT PRIMARY KEY,payload_json TEXT NOT NULL,source_json TEXT NOT NULL,revision INTEGER NOT NULL CHECK(revision>=1),updated_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS album_photos(id TEXT PRIMARY KEY,asset_id TEXT NOT NULL REFERENCES media_assets(asset_id),payload_json TEXT NOT NULL,source_json TEXT NOT NULL,revision INTEGER NOT NULL CHECK(revision>=1),deleted_at INTEGER,updated_at INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS album_photos_page ON album_photos(deleted_at,COALESCE(json_extract(payload_json,'$.photoDate'),'') DESC,json_extract(payload_json,'$.sortOrder') DESC,COALESCE(json_extract(payload_json,'$.createdAt'),'') DESC,id DESC);
CREATE TABLE IF NOT EXISTS album_photo_history(history_id TEXT PRIMARY KEY,album_id TEXT NOT NULL REFERENCES album_photos(id),from_revision INTEGER NOT NULL,to_revision INTEGER NOT NULL,actor_role TEXT NOT NULL,operation_id TEXT NOT NULL,changed_at INTEGER NOT NULL,snapshot_json TEXT NOT NULL,UNIQUE(album_id,to_revision));
