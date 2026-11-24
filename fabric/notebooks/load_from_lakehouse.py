# Fabric notebook alternative to COPY INTO (attach the jq_staging Lakehouse as default).
# Reads the Parquet files that setup_fabric.py uploaded and writes them into the Warehouse
# with the Fabric Spark connector for Data Warehouse. Run 01_schema.sql in the warehouse first.

import com.microsoft.spark.fabric  # noqa: F401  (registers .synapsesql)

WAREHOUSE = "jq_vendor_wh"
for table in ["vendors", "projects", "purchase_orders", "invoices", "deliveries"]:
    df = spark.read.parquet(f"Files/jonoe_query/{table}.parquet")  # noqa: F821
    df.write.mode("append").synapsesql(f"{WAREHOUSE}.dbo.{table}")
    print(table, df.count())
