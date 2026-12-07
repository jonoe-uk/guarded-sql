-- LOCAL DEVELOPMENT ONLY. Creates one read-only SQL login per application role so the
-- warehouse-side grants and RLS are exercised locally exactly as in Fabric.
-- Passwords come from sqlcmd-style variables substituted by data/load_local.py; never commit real ones.

IF SUSER_ID('gs_viewer') IS NULL  CREATE LOGIN gs_viewer  WITH PASSWORD = '$(VIEWER_PASSWORD)',  CHECK_POLICY = OFF;
IF SUSER_ID('gs_analyst') IS NULL CREATE LOGIN gs_analyst WITH PASSWORD = '$(ANALYST_PASSWORD)', CHECK_POLICY = OFF;
IF SUSER_ID('gs_admin') IS NULL   CREATE LOGIN gs_admin   WITH PASSWORD = '$(ADMIN_PASSWORD)',   CHECK_POLICY = OFF;
GO
IF USER_ID('gs_viewer') IS NULL  CREATE USER gs_viewer  FOR LOGIN gs_viewer;
IF USER_ID('gs_analyst') IS NULL CREATE USER gs_analyst FOR LOGIN gs_analyst;
IF USER_ID('gs_admin') IS NULL   CREATE USER gs_admin   FOR LOGIN gs_admin;
GO
ALTER ROLE query_viewer  ADD MEMBER gs_viewer;
ALTER ROLE query_analyst ADD MEMBER gs_analyst;
ALTER ROLE query_admin   ADD MEMBER gs_admin;
GO
