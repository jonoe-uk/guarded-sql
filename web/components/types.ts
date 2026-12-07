export type Cell = string | number | boolean | null;

export type Model = { id: string; label: string; description: string; effort?: string; default: boolean };

export type Me = {
  subject: string;
  email: string | null;
  role: "viewer" | "analyst" | "admin";
  tables: Record<string, string[]>;
  can_view_admin: boolean;
};

export type ConversationSummary = {
  id: string;
  title: string;
  model: string;
  updated_at: number;
  expires_at: number;
  turns: number;
};

export type Message = {
  id: string;
  question: string;
  answer: string;
  sql?: string;
  explanation?: string;
  attempts?: number;
  columns?: string[];
  rows?: Cell[][];
  truncated?: boolean;
  cached?: boolean;
  elapsedMs?: number;
  error?: { code: string; message: string };
  meta?: {
    model?: string;
    modelId?: string;
    latencyMs?: number;
    costUsd?: number;
    requestId?: string;
    servedBy?: string;
    backend?: "python" | "java";
  };
  streaming: boolean;
};
