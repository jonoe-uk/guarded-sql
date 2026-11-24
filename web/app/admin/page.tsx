import { redirect } from "next/navigation";

import { AdminDashboard } from "@/components/AdminDashboard";
import { getViewer } from "@/lib/session";

export const dynamic = "force-dynamic";

export default async function AdminPage() {
  const viewer = await getViewer();
  if (!viewer) redirect("/login");
  // The UI check is cosmetic; the API enforces the admin role on every admin endpoint.
  if (viewer.role !== "admin") redirect("/");
  return <AdminDashboard />;
}
