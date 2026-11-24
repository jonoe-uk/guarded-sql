import { useId } from "react";

/*
 * The jonoe̸ wordmark and e̸ mark, drawn from the official logo files (public/brand/*.svg).
 * Letters use the ink token; the slash cut is drawn in the surface colour behind it,
 * so the mark adapts to light and dark themes exactly as the light/dark logo files do.
 * The logo is artwork, never live text.
 */

function SlashGradient({ id }: { id: string }) {
  return (
    <defs>
      <linearGradient id={id} gradientUnits="userSpaceOnUse" x1="408.2" y1="85.6" x2="509.8" y2="14.4">
        <stop offset="0" stopColor="#EF9859" />
        <stop offset="0.333" stopColor="#E9679B" />
        <stop offset="0.667" stopColor="#983FB8" />
        <stop offset="1" stopColor="#4A6CF7" />
      </linearGradient>
    </defs>
  );
}

type Props = { className?: string; cut?: string; title?: string };

export function Wordmark({ className = "", cut = "var(--surface)", title = "jonoe̸" }: Props) {
  const id = `slash-${useId().replace(/:/g, "")}`;
  return (
    <svg
      role="img"
      aria-label={title}
      viewBox="-4 -6 526 112"
      className={className}
      fill="none"
      strokeLinecap="round"
      strokeLinejoin="round"
    >
      <SlashGradient id={id} />
      <g stroke="var(--ink)" strokeWidth="22">
        <path d="M50 11 V50 A39 39 0 0 1 11 89" />
        <circle cx="123" cy="50" r="39" />
        <path d="M196 89 V50 A39 39 0 0 1 274 50 V89" />
        <circle cx="347" cy="50" r="39" />
        <path d="M490.9 27.6 A39 39 0 1 0 488.9 75.1" />
      </g>
      <line x1="408.2" y1="85.6" x2="509.8" y2="14.4" stroke={cut} strokeWidth="28" />
      <line x1="408.2" y1="85.6" x2="509.8" y2="14.4" stroke={`url(#${id})`} strokeWidth="16" />
    </svg>
  );
}

/** The e̸ on its dark rounded tile (the app icon). Same artwork in both themes. */
export function MarkTile({ className = "", title }: { className?: string; title?: string }) {
  const id = `mark-${useId().replace(/:/g, "")}`;
  return (
    <svg
      viewBox="0 0 512 512"
      className={className}
      fill="none"
      {...(title ? { role: "img", "aria-label": title } : { "aria-hidden": true })}
    >
      <rect width="512" height="512" rx="116" fill="#07070D" />
      <g transform="translate(256 256) scale(2.5) translate(-459 -50)" strokeLinecap="round" strokeLinejoin="round">
        <SlashGradient id={id} />
        <path d="M490.9 27.6 A39 39 0 1 0 488.9 75.1" stroke="#F4F5F8" strokeWidth="22" />
        <line x1="408.2" y1="85.6" x2="509.8" y2="14.4" stroke="#07070D" strokeWidth="28" />
        <line x1="408.2" y1="85.6" x2="509.8" y2="14.4" stroke={`url(#${id})`} strokeWidth="16" />
      </g>
    </svg>
  );
}
