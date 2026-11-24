import type { Metadata } from "next";

import "./globals.css";

export const metadata: Metadata = {
  title: "jonoe̸ Query",
  description: "Ask questions about vendor data in plain English. A JONOE Technologies demo.",
  robots: { index: false },
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="en-GB">
      <body className="min-h-screen font-sans antialiased">{children}</body>
    </html>
  );
}
