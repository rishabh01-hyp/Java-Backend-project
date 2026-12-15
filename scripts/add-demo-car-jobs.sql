-- Optional demo data. Launch the updated app once to create the job ID sequence.
-- Select the repair shop database, then run this file in one MySQL session.
-- Leaves existing jobs, stock, and customers unchanged. Safe to rerun.
START TRANSACTION;

SELECT next_number INTO @demo_next FROM job_id_sequence WHERE sequence_key = 1 FOR UPDATE;
SET @add_corolla = NOT EXISTS (SELECT 1 FROM repair_jobs WHERE registration = 'DEMOCOROLLA');
SET @add_elantra = NOT EXISTS (SELECT 1 FROM repair_jobs WHERE registration = 'DEMOELANTRA');
SET @elantra_number = @demo_next + @add_corolla;
SET @corolla_id = CONCAT('JOB-', LPAD(@demo_next, GREATEST(6, CHAR_LENGTH(@demo_next)), '0'));
SET @elantra_id = CONCAT('JOB-', LPAD(@elantra_number, GREATEST(6, CHAR_LENGTH(@elantra_number)), '0'));

INSERT INTO repair_jobs (id, device, issue, registration, booked_on, labour_charge)
SELECT @corolla_id, 'Toyota Corolla (2017)', 'Routine oil and filter service', 'DEMOCOROLLA', CURRENT_DATE, 900.00
WHERE @add_corolla
UNION ALL
SELECT @elantra_id, 'Hyundai Elantra (2018)', 'Brake noise during low-speed stops', 'DEMOELANTRA', CURRENT_DATE, 1200.00
WHERE @add_elantra;

INSERT INTO job_tasks (job_id, description)
SELECT @corolla_id, 'Replace engine oil and filter' WHERE @add_corolla
UNION ALL SELECT @corolla_id, 'Inspect tyres and check fluid levels' WHERE @add_corolla
UNION ALL SELECT @elantra_id, 'Inspect brake pads and rotors' WHERE @add_elantra
UNION ALL SELECT @elantra_id, 'Road-test to confirm the noise' WHERE @add_elantra;

UPDATE job_id_sequence SET next_number = @demo_next + @add_corolla + @add_elantra WHERE sequence_key = 1;
COMMIT;

SELECT @add_corolla + @add_elantra AS demo_jobs_added;
