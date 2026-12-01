import { redirect } from "next/navigation";

import { ChatApp } from "@/components/ChatApp";
import { getViewer } from "@/lib/session";

export const dynamic = "force-dynamic";

export default async function Home() {
  const viewer = await getViewer();
  if (!viewer) redirect("/login");
  return <ChatApp viewer={viewer} />;
}
