-- Permanent cleanup. Back up your database first and close the Java app.
-- In MySQL Workbench select your repair shop database, then run the entire file.
-- Keeps all Honda Civic jobs, the two demo registrations, and today's/newer jobs.
-- Deletes other jobs booked before today (and old jobs with no booking date),
-- including their part usage/bills. Does not adjust stock or delete staff accounts.

DROP TEMPORARY TABLE IF EXISTS old_jobs_to_remove;
CREATE TEMPORARY TABLE old_jobs_to_remove (
    id VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin PRIMARY KEY
) ENGINE=InnoDB;

START TRANSACTION;

SET @civic_pattern = '(^|[^[:alnum:]])honda[[:space:]]+civic([^[:alnum:]]|$)';
SET @civic_found = EXISTS (SELECT 1 FROM repair_jobs WHERE LOWER(device) REGEXP @civic_pattern);

-- If the Civic can't be found, do not delete anything from this database.
INSERT INTO old_jobs_to_remove (id)
SELECT id
FROM repair_jobs
WHERE @civic_found = 1
  AND NOT (LOWER(device) REGEXP @civic_pattern)
  AND COALESCE(registration, '') NOT IN ('DEMOCOROLLA', 'DEMOELANTRA')
  AND (booked_on < CURRENT_DATE OR booked_on IS NULL);

SELECT j.id, j.device, j.booked_on AS booking_date_being_removed
FROM repair_jobs AS j JOIN old_jobs_to_remove AS old ON old.id = j.id
ORDER BY j.id;

DELETE u FROM part_usage AS u JOIN old_jobs_to_remove AS old ON old.id = u.job_id;
DELETE u FROM urgent_jobs AS u JOIN old_jobs_to_remove AS old ON old.id = u.job_id;
DELETE p FROM job_progress AS p JOIN old_jobs_to_remove AS old ON old.id = p.job_id;
DELETE t FROM job_tasks AS t JOIN old_jobs_to_remove AS old ON old.id = t.job_id;
DELETE c FROM job_contacts AS c JOIN old_jobs_to_remove AS old ON old.id = c.job_id;
DELETE j FROM repair_jobs AS j JOIN old_jobs_to_remove AS old ON old.id = j.id;
SET @removed_count = ROW_COUNT();

COMMIT;

SELECT @civic_found AS honda_civic_found, @removed_count AS jobs_removed;
DROP TEMPORARY TABLE old_jobs_to_remove;
