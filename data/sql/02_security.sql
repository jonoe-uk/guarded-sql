-- Defence in depth: warehouse-side RBAC that mirrors the API's allowlists.
-- Runs unchanged on Microsoft Fabric Warehouse and SQL Server 2022.
--   * Object/column-level security: GRANT SELECT per role (invoice money columns admin-only)
--   * Row-level security: confidential projects visible to query_admin only
-- Principals are added to these roles separately:
--   Fabric: fabric/sql/10_principals.sql (Entra ID service principals)
--   Local:  data/sql/03_local_logins.sql (SQL logins, dev only)

IF EXISTS (SELECT 1 FROM sys.security_policies WHERE name = 'project_confidentiality')
    DROP SECURITY POLICY security.project_confidentiality;
GO
IF OBJECT_ID('security.fn_project_visible') IS NOT NULL
    DROP FUNCTION security.fn_project_visible;
GO
IF SCHEMA_ID('security') IS NULL EXEC('CREATE SCHEMA security');
GO

IF DATABASE_PRINCIPAL_ID('query_viewer') IS NULL CREATE ROLE query_viewer;
IF DATABASE_PRINCIPAL_ID('query_analyst') IS NULL CREATE ROLE query_analyst;
IF DATABASE_PRINCIPAL_ID('query_admin') IS NULL CREATE ROLE query_admin;
GO

-- viewer: suppliers and projects only
GRANT SELECT ON dbo.vendors  TO query_viewer;
GRANT SELECT ON dbo.projects TO query_viewer;

-- analyst: everything except financial columns on invoices
GRANT SELECT ON dbo.vendors         TO query_analyst;
GRANT SELECT ON dbo.projects        TO query_analyst;
GRANT SELECT ON dbo.purchase_orders TO query_analyst;
GRANT SELECT ON dbo.deliveries      TO query_analyst;
GRANT SELECT ON dbo.invoices (invoice_id, invoice_number, po_id, vendor_id,
                              invoice_date, due_date, paid_date, status) TO query_analyst;

-- admin: everything
GRANT SELECT ON dbo.vendors         TO query_admin;
GRANT SELECT ON dbo.projects        TO query_admin;
GRANT SELECT ON dbo.purchase_orders TO query_admin;
GRANT SELECT ON dbo.deliveries      TO query_admin;
GRANT SELECT ON dbo.invoices        TO query_admin;
GO

CREATE FUNCTION security.fn_project_visible(@is_confidential BIT)
RETURNS TABLE
WITH SCHEMABINDING
AS
RETURN
    SELECT 1 AS visible
    WHERE @is_confidential = 0
       OR IS_ROLEMEMBER('query_admin') = 1
       OR IS_ROLEMEMBER('db_owner') = 1;
GO

CREATE SECURITY POLICY security.project_confidentiality
    ADD FILTER PREDICATE security.fn_project_visible(is_confidential) ON dbo.projects
    WITH (STATE = ON);
GO
