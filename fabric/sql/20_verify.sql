-- Run while connected as each principal to confirm warehouse-side enforcement.
SELECT USER_NAME() AS me,
       IS_ROLEMEMBER('query_viewer')  AS viewer,
       IS_ROLEMEMBER('query_analyst') AS analyst,
       IS_ROLEMEMBER('query_admin')   AS admin;
SELECT COUNT(*) AS visible_projects FROM dbo.projects;           -- confidential ones hidden unless admin
SELECT TOP 1 invoice_number FROM dbo.invoices;                    -- fails for viewer
SELECT TOP 1 total_gbp FROM dbo.invoices;                         -- fails for viewer and analyst
