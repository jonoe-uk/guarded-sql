/** Backends the UI can switch between. Shared by server and client code (no secrets here). */
export const BACKENDS = {
  python: { id: "python", label: "Python", stack: "FastAPI" },
  java: { id: "java", label: "Java", stack: "Spring Boot" },
} as const;

export type BackendId = keyof typeof BACKENDS;

export const BACKEND_COOKIE = "gs_backend";

export function isBackendId(v: unknown): v is BackendId {
  return v === "python" || v === "java";
}

export type BackendOption = {
  id: BackendId;
  label: string;
  stack: string;
  configured: boolean;
  healthy: boolean;
};
