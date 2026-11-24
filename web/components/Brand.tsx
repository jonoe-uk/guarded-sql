export function Brand({ className = "" }: { className?: string }) {
  return (
    <span className={`font-semibold tracking-tight ${className}`} aria-label="jonoe Query">
      jono<span className="text-accent">e̸</span>
      <span className="ml-1.5 font-normal text-muted">Query</span>
    </span>
  );
}
