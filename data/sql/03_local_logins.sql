-- LOCAL DEVELOPMENT ONLY. Creates one read-only SQL login per application role so the
-- warehouse-side grants and RLS are exercised locally exactly as in Fabric.
-- Passwords come from sqlcmd-style variables substituted by data/load_local.py; never commit real ones.

IF SUSER_ID('jq_viewer') IS NULL  CREATE LOGIN jq_viewer  WITH PASSWORD = '$(VIEWER_PASSWORD)',  CHECK_POLICY = OFF;
IF SUSER_ID('jq_analyst') IS NULL CREATE LOGIN jq_analyst WITH PASSWORD = '$(ANALYST_PASSWORD)', CHECK_POLICY = OFF;
IF SUSER_ID('jq_admin') IS NULL   CREATE LOGIN jq_admin   WITH PASSWORD = '$(ADMIN_PASSWORD)',   CHECK_POLICY = OFF;
GO
IF USER_ID('jq_viewer') IS NULL  CREATE USER jq_viewer  FOR LOGIN jq_viewer;
IF USER_ID('jq_analyst') IS NULL CREATE USER jq_analyst FOR LOGIN jq_analyst;
IF USER_ID('jq_admin') IS NULL   CREATE USER jq_admin   FOR LOGIN jq_admin;
GO
ALTER ROLE query_viewer  ADD MEMBER jq_viewer;
ALTER ROLE query_analyst ADD MEMBER jq_analyst;
ALTER ROLE query_admin   ADD MEMBER jq_admin;
GO
