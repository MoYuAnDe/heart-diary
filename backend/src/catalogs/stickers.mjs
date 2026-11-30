export const readStickers=db=>db.prepare('SELECT id,label,asset_id,enabled,state,sort_order FROM stickers ORDER BY sort_order,id').all();
