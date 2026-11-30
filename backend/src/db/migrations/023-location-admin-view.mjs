export const locationAdminViewSchemaVersion = 23;

const consentColumns = {
  admin_view_allowed: 'INTEGER NOT NULL DEFAULT 0 CHECK(admin_view_allowed IN (0,1))',
  last_admin_view_operation_id: 'TEXT',
  last_admin_view_operation_hash: 'TEXT',
};

const addColumn = (name, definition) => `ALTER TABLE location_role_state ADD COLUMN ${name} ${definition};`;
const clearGrant = `
CREATE TRIGGER IF NOT EXISTS location_admin_view_invalidated
AFTER UPDATE OF primary_device_id, enabled ON location_role_state
WHEN NEW.admin_view_allowed=1 AND (NEW.primary_device_id IS NOT OLD.primary_device_id OR NEW.enabled=0)
BEGIN
 UPDATE location_role_state SET admin_view_allowed=0 WHERE role=OLD.role;
END;
`;

export const locationAdminViewDDL = Object.entries(consentColumns)
  .map(([name, definition]) => addColumn(name, definition)).join('\n') + clearGrant;

export function migrateLocationAdminView(db) {
  const columns = new Set(db.pragma('table_info(location_role_state)').map(column => column.name));
  for (const [name, definition] of Object.entries(consentColumns)) {
    if (!columns.has(name)) db.exec(addColumn(name, definition));
  }
  db.exec(clearGrant);
}
