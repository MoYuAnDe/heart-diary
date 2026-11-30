// Rebuild only tables in new dedicated synthetic copies, with no global setting changes.
export function mutateSchema(db,kind){
 const edits={type:['entity_versions','revision INTEGER','revision TEXT'],primary:['entity_versions',',PRIMARY KEY(couple_id,entity_type,entity_id)',''],unique:['notifications','event_key TEXT UNIQUE NOT NULL','event_key TEXT NOT NULL'],foreign:['media_links',' REFERENCES media_assets(asset_id)','']};
 const [table,from,to]=edits[kind],sql=db.prepare("SELECT sql FROM sqlite_master WHERE type='table' AND name=?").get(table).sql;if(!sql.includes(from))throw Error('MUTATION_NOT_APPLIED');const temp=table+'__synthetic';db.pragma('foreign_keys=OFF');try{db.exec(sql.replace(from,to).replace(table+'(',temp+'('));db.exec('INSERT INTO '+temp+' SELECT * FROM '+table+'; DROP TABLE '+table+'; ALTER TABLE '+temp+' RENAME TO '+table)}finally{db.pragma('foreign_keys=ON')}
}
