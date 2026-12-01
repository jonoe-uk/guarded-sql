-- jonoe̸ Query: synthetic vendor-management schema.
-- Written in the T-SQL subset shared by Microsoft Fabric Warehouse and SQL Server 2022:
-- VARCHAR (not NVARCHAR), DATE, DECIMAL, BIT, no enforced constraints, no DEFAULTs.
-- All data is synthetic (see data/generate.py).

-- The RLS policy is schema-bound to dbo.projects; drop it first so a re-seed is idempotent.
IF EXISTS (SELECT 1 FROM sys.security_policies WHERE name = 'project_confidentiality')
    DROP SECURITY POLICY security.project_confidentiality;

IF OBJECT_ID('dbo.deliveries') IS NOT NULL DROP TABLE dbo.deliveries;
IF OBJECT_ID('dbo.invoices') IS NOT NULL DROP TABLE dbo.invoices;
IF OBJECT_ID('dbo.purchase_orders') IS NOT NULL DROP TABLE dbo.purchase_orders;
IF OBJECT_ID('dbo.projects') IS NOT NULL DROP TABLE dbo.projects;
IF OBJECT_ID('dbo.vendors') IS NOT NULL DROP TABLE dbo.vendors;

CREATE TABLE dbo.vendors (
    vendor_id       INT          NOT NULL,
    vendor_name     VARCHAR(120) NOT NULL,
    category        VARCHAR(40)  NOT NULL,
    country         VARCHAR(60)  NOT NULL,
    region          VARCHAR(20)  NOT NULL,
    risk_rating     VARCHAR(10)  NOT NULL,
    onboarded_date  DATE         NOT NULL,
    is_active       BIT          NOT NULL
);

CREATE TABLE dbo.projects (
    project_id          INT          NOT NULL,
    project_code        VARCHAR(12)  NOT NULL,
    project_name        VARCHAR(120) NOT NULL,
    region              VARCHAR(20)  NOT NULL,
    department          VARCHAR(40)  NOT NULL,
    status              VARCHAR(20)  NOT NULL,
    start_date          DATE         NOT NULL,
    end_date            DATE         NULL,
    budget_gbp          DECIMAL(18, 2) NOT NULL,
    is_confidential     BIT          NOT NULL
);

CREATE TABLE dbo.purchase_orders (
    po_id             INT            NOT NULL,
    po_number         VARCHAR(16)    NOT NULL,
    vendor_id         INT            NOT NULL,
    project_id        INT            NOT NULL,
    order_date        DATE           NOT NULL,
    status            VARCHAR(20)    NOT NULL,
    total_amount_gbp  DECIMAL(18, 2) NOT NULL
);

CREATE TABLE dbo.invoices (
    invoice_id      INT            NOT NULL,
    invoice_number  VARCHAR(16)    NOT NULL,
    po_id           INT            NOT NULL,
    vendor_id       INT            NOT NULL,
    invoice_date    DATE           NOT NULL,
    due_date        DATE           NOT NULL,
    paid_date       DATE           NULL,
    status          VARCHAR(20)    NOT NULL,
    amount_gbp      DECIMAL(18, 2) NOT NULL,
    tax_gbp         DECIMAL(18, 2) NOT NULL,
    total_gbp       DECIMAL(18, 2) NOT NULL
);

CREATE TABLE dbo.deliveries (
    delivery_id     INT          NOT NULL,
    po_id           INT          NOT NULL,
    vendor_id       INT          NOT NULL,
    promised_date   DATE         NOT NULL,
    delivered_date  DATE         NULL,
    status          VARCHAR(20)  NOT NULL,
    quantity        INT          NOT NULL,
    on_time         BIT          NULL
);
