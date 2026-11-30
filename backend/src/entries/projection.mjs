// Legacy replies are stored in their own comment records. Strip their old
// inline copies from the public diary projection without mutating the source.
export function publicEntry(entry) {
  const value = structuredClone(entry);
  const replyFields = ['reply', 'replyRole', 'replyCreatedAt', 'replyUpdatedAt'];
  for (const field of replyFields) delete value[field];
  if (value.legacyMetadata) {
    for (const field of replyFields) delete value.legacyMetadata[field];
  }
  return value;
}
