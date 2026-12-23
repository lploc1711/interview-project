db = db.getSiblingDB('insurpay_read');

db.createCollection('policies_view');

// Compound index for keyset pagination & status filtering (Phase 4)
db.policies_view.createIndex(
  { userId: 1, status: 1, issuedAt: -1, _id: -1 },
  { name: 'idx_policies_user_status_issued_id' }
);
