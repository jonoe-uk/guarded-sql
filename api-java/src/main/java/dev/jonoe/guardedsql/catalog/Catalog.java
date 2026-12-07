package dev.jonoe.guardedsql.catalog;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Schema catalog: the only description of the warehouse the model sees. Hand-maintained metadata,
 * never sampled data. Mirrors api/app/catalog.py; CatalogTest checks both against the DDL.
 */
public final class Catalog {

    public record Column(String name, String type, String description, List<String> values) {
        Column(String name, String type, String description) {
            this(name, type, description, List.of());
        }
    }

    public record Table(String name, String description, List<Column> columns, List<String> joins) {
        public List<String> columnNames() {
            return columns.stream().map(Column::name).toList();
        }

        public boolean hasColumn(String col) {
            return columns.stream().anyMatch(c -> c.name().equalsIgnoreCase(col));
        }
    }

    public static final String SCHEMA = "dbo";
    public static final String DATA_AS_OF = "2026-06-30";

    private static final List<String> REGIONS = List.of("UK", "EMEA", "Americas", "APAC");

    public static final Map<String, Table> TABLES = build(
            new Table("vendors", "Suppliers the organisation buys from.", List.of(
                    new Column("vendor_id", "INT", "Primary key"),
                    new Column("vendor_name", "VARCHAR(120)", "Supplier trading name"),
                    new Column("category", "VARCHAR(40)", "What the supplier provides", List.of(
                            "IT Services", "Construction", "Facilities", "Logistics", "Consulting",
                            "Software", "Hardware", "Marketing", "Legal", "Catering")),
                    new Column("country", "VARCHAR(60)", "Country of registration"),
                    new Column("region", "VARCHAR(20)", "Commercial region", REGIONS),
                    new Column("risk_rating", "VARCHAR(10)", "Supplier risk assessment", List.of("Low", "Medium", "High")),
                    new Column("onboarded_date", "DATE", "Date the supplier was approved"),
                    new Column("is_active", "BIT", "1 if the supplier can currently be used")), List.of()),
            new Table("projects", "Internal projects that raise purchase orders.", List.of(
                    new Column("project_id", "INT", "Primary key"),
                    new Column("project_code", "VARCHAR(12)", "Human-readable code, e.g. PRJ-0007"),
                    new Column("project_name", "VARCHAR(120)", "Project title"),
                    new Column("region", "VARCHAR(20)", "Delivery region", REGIONS),
                    new Column("department", "VARCHAR(40)", "Sponsoring department", List.of(
                            "Operations", "Finance", "Technology", "Estates", "Marketing", "HR")),
                    new Column("status", "VARCHAR(20)", "Lifecycle status", List.of(
                            "Planned", "Active", "On Hold", "Completed", "Cancelled")),
                    new Column("start_date", "DATE", "Project start"),
                    new Column("end_date", "DATE", "Project end; NULL while not finished"),
                    new Column("budget_gbp", "DECIMAL(18,2)", "Approved budget in GBP"),
                    new Column("is_confidential", "BIT", "1 for confidential projects")), List.of()),
            new Table("purchase_orders", "Purchase orders raised against a vendor for a project.", List.of(
                    new Column("po_id", "INT", "Primary key"),
                    new Column("po_number", "VARCHAR(16)", "e.g. PO-100001"),
                    new Column("vendor_id", "INT", "FK to vendors.vendor_id"),
                    new Column("project_id", "INT", "FK to projects.project_id"),
                    new Column("order_date", "DATE", "Date the PO was raised"),
                    new Column("status", "VARCHAR(20)", "PO status", List.of("Draft", "Approved", "Fulfilled", "Cancelled")),
                    new Column("total_amount_gbp", "DECIMAL(18,2)", "PO value in GBP")),
                    List.of("purchase_orders.vendor_id = vendors.vendor_id",
                            "purchase_orders.project_id = projects.project_id")),
            new Table("invoices", "Supplier invoices billed against purchase orders.", List.of(
                    new Column("invoice_id", "INT", "Primary key"),
                    new Column("invoice_number", "VARCHAR(16)", "e.g. INV-200001"),
                    new Column("po_id", "INT", "FK to purchase_orders.po_id"),
                    new Column("vendor_id", "INT", "FK to vendors.vendor_id"),
                    new Column("invoice_date", "DATE", "Date issued"),
                    new Column("due_date", "DATE", "Payment due date"),
                    new Column("paid_date", "DATE", "Date paid; NULL if unpaid"),
                    new Column("status", "VARCHAR(20)", "Payment status", List.of("Open", "Paid", "Overdue", "Disputed")),
                    new Column("amount_gbp", "DECIMAL(18,2)", "Net amount in GBP (financial)"),
                    new Column("tax_gbp", "DECIMAL(18,2)", "VAT in GBP (financial)"),
                    new Column("total_gbp", "DECIMAL(18,2)", "Gross amount = amount_gbp + tax_gbp (financial)")),
                    List.of("invoices.po_id = purchase_orders.po_id", "invoices.vendor_id = vendors.vendor_id")),
            new Table("deliveries", "Deliveries made against purchase orders.", List.of(
                    new Column("delivery_id", "INT", "Primary key"),
                    new Column("po_id", "INT", "FK to purchase_orders.po_id"),
                    new Column("vendor_id", "INT", "FK to vendors.vendor_id"),
                    new Column("promised_date", "DATE", "Date the vendor committed to"),
                    new Column("delivered_date", "DATE", "Actual delivery date; NULL if not delivered"),
                    new Column("status", "VARCHAR(20)", "Delivery status", List.of("Scheduled", "Delivered", "Late")),
                    new Column("quantity", "INT", "Units delivered"),
                    new Column("on_time", "BIT", "1 if delivered on or before promised_date; NULL if not delivered")),
                    List.of("deliveries.po_id = purchase_orders.po_id", "deliveries.vendor_id = vendors.vendor_id")));

    private static Map<String, Table> build(Table... tables) {
        Map<String, Table> m = new LinkedHashMap<>();
        for (Table t : tables) {
            m.put(t.name(), t);
        }
        return Map.copyOf(m);
    }

    private Catalog() {}
}
