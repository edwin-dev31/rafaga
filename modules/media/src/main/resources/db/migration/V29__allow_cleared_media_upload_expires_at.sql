-- MediaCleanupJob clears both upload_key and upload_expires_at after deleting
-- orphaned staging objects from R2 (matching MediaAsset.clearUploadKey()).
ALTER TABLE media_assets
    ALTER COLUMN upload_expires_at DROP NOT NULL;
