-- First-administrator provisioning and branch creation (owner decisions 2026-12-04).
--
-- The organization's main branch is created together with the first administrator, through the
-- one-time provisioning endpoint called by the company site. Existing branches are not main;
-- which one is can't be guessed here.
ALTER TABLE branch_table
    ADD COLUMN is_main BOOLEAN NOT NULL DEFAULT FALSE;

-- At most one main branch.
CREATE UNIQUE INDEX branch_table_one_main_branch
    ON branch_table (is_main)
    WHERE is_main;

-- Administrators can now add branches, so two branches can't share a name, whatever the case.
-- This fails if two existing branches already share a name: rename one first.
CREATE UNIQUE INDEX branch_table_name_unique
    ON branch_table (LOWER(name));
