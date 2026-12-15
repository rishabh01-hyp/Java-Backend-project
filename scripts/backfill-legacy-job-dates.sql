-- One-time demo-data backfill. Select your repair shop database before running.
-- These dates are estimates, not actual booking or pickup dates. Reports use them.
-- Run the whole script in one MySQL session. Requires CREATE TEMPORARY TABLES.

SET @demo_oldest = CURRENT_DATE - INTERVAL 2 MONTH;
SET @demo_newest = CURRENT_DATE - INTERVAL 1 MONTH;

DROP TEMPORARY TABLE IF EXISTS demo_legacy_job_dates;
CREATE TEMPORARY TABLE demo_legacy_job_dates (
    id VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin PRIMARY KEY,
    booking_date DATE NOT NULL
) ENGINE=InnoDB;

START TRANSACTION;

-- An existing pickup date, if any, is an upper bound for the generated booking.
-- Skip a job if its recorded pickup predates the entire requested range.
INSERT INTO demo_legacy_job_dates (id, booking_date)
SELECT j.id, DATE_ADD(@demo_oldest, INTERVAL FLOOR(RAND() * (1 + DATEDIFF(
    LEAST(@demo_newest, COALESCE(j.picked_up_on, @demo_newest)), @demo_oldest))) DAY)
FROM repair_jobs AS j
WHERE j.booked_on IS NULL
  AND (j.picked_up_on IS NULL OR j.picked_up_on >= @demo_oldest);

UPDATE repair_jobs AS j
JOIN demo_legacy_job_dates AS d ON d.id = j.id
LEFT JOIN job_progress AS p ON p.job_id = j.id
SET j.booked_on = d.booking_date,
    j.picked_up_on = CASE
        WHEN p.status = 'DELIVERED' AND j.picked_up_on IS NULL
        THEN LEAST(@demo_newest, DATE_ADD(d.booking_date, INTERVAL (1 + FLOOR(RAND() * 7)) DAY))
        ELSE j.picked_up_on
    END
WHERE j.booked_on IS NULL;

SELECT ROW_COUNT() AS legacy_jobs_updated;
COMMIT;

DROP TEMPORARY TABLE demo_legacy_job_dates;
