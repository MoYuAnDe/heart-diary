export const readEntryMoods=db=>db.prepare('SELECT id,label,enabled,sort_order FROM entry_moods ORDER BY sort_order,id').all();
