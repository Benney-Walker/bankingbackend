-- The ADMINISTRATOR role was renamed MANAGER in code (owner, 2026-12-11). Rows saved before the
-- rename would no longer load, so they are renamed too (owner decision 2026-12-22).
UPDATE staff_roles SET role = 'MANAGER' WHERE role = 'ADMINISTRATOR';
