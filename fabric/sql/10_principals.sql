-- Map the API's three read-only Entra ID identities to the warehouse roles.
-- $(VIEWER_SP) etc. are display names of service principals or user-assigned managed identities,
-- substituted by fabric/setup_fabric.py. Run as a workspace Admin.
-- These identities get NO workspace role: they are shared on the warehouse with "Read" only,
-- so the T-SQL GRANTs and RLS in data/sql/02_security.sql are what decide what they can see.

IF DATABASE_PRINCIPAL_ID('$(VIEWER_SP)') IS NULL  CREATE USER [$(VIEWER_SP)]  FROM EXTERNAL PROVIDER;
IF DATABASE_PRINCIPAL_ID('$(ANALYST_SP)') IS NULL CREATE USER [$(ANALYST_SP)] FROM EXTERNAL PROVIDER;
IF DATABASE_PRINCIPAL_ID('$(ADMIN_SP)') IS NULL   CREATE USER [$(ADMIN_SP)]   FROM EXTERNAL PROVIDER;
GO
ALTER ROLE query_viewer  ADD MEMBER [$(VIEWER_SP)];
ALTER ROLE query_analyst ADD MEMBER [$(ANALYST_SP)];
ALTER ROLE query_admin   ADD MEMBER [$(ADMIN_SP)];
GO
