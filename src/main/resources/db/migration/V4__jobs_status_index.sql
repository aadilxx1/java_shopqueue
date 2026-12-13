-- Admin listing: GET /api/jobs?status=FAILED, newest first. Finished jobs are the ones
-- that accumulate, so the index covers only them. PENDING and RUNNING jobs are few and
-- already have their own partial indexes from V1, which this one deliberately doesn't
-- overlap (the claim and reaper queries keep using those).
CREATE INDEX jobs_finished_updated_idx ON jobs (status, updated_at DESC)
    WHERE status IN ('SUCCEEDED', 'FAILED');
