import React from 'react';

interface GliderCharacterProps {
  className?: string;
  blink?: boolean;
  /** Optional eye shift (-1..1) so cursor eyes look where it glides */
  lookX?: number;
  lookY?: number;
}

/**
 * Playful rounded white delta/kite mascot with expressive black eyes,
 * used on the iconic cobalt GO button and as the gliding on-screen cursor.
 */
export const GliderCharacter: React.FC<GliderCharacterProps> = ({
  className = 'w-12 h-12',
  blink = true,
  lookX = 0,
  lookY = 0,
}) => {
  const dx = Math.max(-1.8, Math.min(1.8, lookX * 1.8));
  const dy = Math.max(-1.4, Math.min(1.4, lookY * 1.4));

  return (
    <svg
      viewBox="0 0 64 64"
      fill="none"
      className={className}
      aria-hidden="true"
    >
      {/* Rounded triangular glider body */}
      <path
        d="M11.5 13.5C10.5 7.5 16.5 3 22 6L52.5 22.8C58 25.8 58 33.7 52.5 36.7L24.5 52C18.5 55.3 11.4 51.3 11.2 44.5L10.3 19.5C10.2 17.5 10.7 15.4 11.5 13.5Z"
        fill="#FFFFFF"
      />
      {/* Friendly expressive pill eyes */}
      <g className={blink ? 'animate-eye-blink' : undefined}>
        <rect
          x={22.5 + dx}
          y={22 + dy}
          width="5.2"
          height="9.2"
          rx="2.6"
          fill="#0B1120"
        />
        <rect
          x={32.2 + dx}
          y={22 + dy}
          width="5.2"
          height="9.2"
          rx="2.6"
          fill="#0B1120"
        />
      </g>
    </svg>
  );
};
