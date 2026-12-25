import React, { useId } from 'react';

interface GliderLogoProps {
  className?: string;
  animated?: boolean;
  isLive?: boolean;
}

/**
 * Playful smiling cloud mascot wearing indigo headphones with mint ear accents,
 * crafted to match the friendly white/indigo assistant design.
 */
export const GliderCharacter: React.FC<GliderLogoProps> = ({
  className = 'w-40 h-40',
  animated = true,
  isLive = false,
}) => {
  const uid = useId().replace(/:/g, '');
  const cloudGradId = `cloudGrad-${uid}`;
  return (
    <svg
      viewBox="0 0 200 180"
      fill="none"
      className={`${className} ${animated ? 'animate-gentle-float' : ''}`}
      aria-hidden="true"
    >
      {/* Soft ground shadow */}
      <ellipse cx="100" cy="158" rx="46" ry="8" fill="#5242D6" fillOpacity="0.12" />

      {/* Outer white sticker contour */}
      <path
        d="M52 126C35 126 24 112 24 96C24 81 34 69 48 67C50 43 71 25 97 25C120 25 139 39 146 60C162 62 175 76 175 94C175 112 161 126 143 126H52Z"
        fill="#FFFFFF"
      />

      {/* Headphone arc behind/over top */}
      <path
        d="M42 96C42 54 67 28 100 28C133 28 158 54 158 96"
        stroke="#4B3EC9"
        strokeWidth="12"
        strokeLinecap="round"
      />
      <path
        d="M44 92C44 54 68 31 100 31C132 31 156 54 156 92"
        stroke="#7C6EF0"
        strokeWidth="4.5"
        strokeLinecap="round"
      />

      {/* Cloud body */}
      <path
        d="M56 124C39 124 30 112 30 98C30 85 39 74 52 72C55 51 73 36 96 36C116 36 133 49 139 67C154 69 166 81 166 96C166 112 154 124 137 124C126 132 114 136 100 136C84 136 69 132 56 124Z"
        fill={`url(#${cloudGradId})`}
        stroke="#2F266B"
        strokeWidth="6"
        strokeLinejoin="round"
      />

      {/* Rosy cheeks */}
      <ellipse cx="69" cy="103" rx="8" ry="4.5" fill="#F9A8D4" fillOpacity="0.85" />
      <ellipse cx="131" cy="103" rx="8" ry="4.5" fill="#F9A8D4" fillOpacity="0.85" />

      {/* Expressive blinking eyes */}
      <g className={animated ? 'animate-mascot-blink' : undefined}>
        <ellipse cx="81" cy="87" rx="5.5" ry="7.8" fill="#231D4E" />
        <ellipse cx="119" cy="87" rx="5.5" ry="7.8" fill="#231D4E" />
        <circle cx="83" cy="84" r="1.9" fill="#FFFFFF" />
        <circle cx="121" cy="84" r="1.9" fill="#FFFFFF" />
      </g>

      {/* Friendly smile */}
      <path
        d={isLive ? 'M88 102C92 110 108 110 112 102' : 'M88 103C93 111 107 111 112 103'}
        stroke="#231D4E"
        strokeWidth="5"
        strokeLinecap="round"
      />

      {/* Left headphone cup */}
      <g>
        <rect
          x="22"
          y="78"
          width="24"
          height="42"
          rx="12"
          transform="rotate(-10 34 99)"
          fill="#5B4BE0"
          stroke="#2F266B"
          strokeWidth="5"
        />
        <rect
          x="30"
          y="88"
          width="7"
          height="20"
          rx="3.5"
          transform="rotate(-10 33.5 98)"
          fill="#5EEAD4"
        />
      </g>

      {/* Right headphone cup */}
      <g>
        <rect
          x="154"
          y="78"
          width="24"
          height="42"
          rx="12"
          transform="rotate(10 166 99)"
          fill="#5B4BE0"
          stroke="#2F266B"
          strokeWidth="5"
        />
        <rect
          x="163"
          y="88"
          width="7"
          height="20"
          rx="3.5"
          transform="rotate(10 166.5 98)"
          fill="#5EEAD4"
        />
      </g>

      <defs>
        <linearGradient id={cloudGradId} x1="100" y1="36" x2="100" y2="136" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stopColor="#FFFFFF" />
          <stop offset="100%" stopColor="#EEF0FF" />
        </linearGradient>
      </defs>
    </svg>
  );
};

/** 4-color Gemini sparkle icon matching the screenshot */
export const GeminiSparkle: React.FC<{ className?: string }> = ({ className = 'h-5 w-5' }) => {
  const uid = useId().replace(/:/g, '');
  const gradId = `gemSpark-${uid}`;
  return (
    <svg viewBox="0 0 24 24" className={className} fill="none" aria-hidden="true">
      <path
        d="M12 2C12 7.5 16.5 12 22 12C16.5 12 12 16.5 12 22C12 16.5 7.5 12 2 12C7.5 12 12 7.5 12 2Z"
        fill={`url(#${gradId})`}
      />
      <defs>
        <linearGradient id={gradId} x1="2" y1="2" x2="22" y2="22" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stopColor="#4285F4" />
          <stop offset="35%" stopColor="#9B72CB" />
          <stop offset="70%" stopColor="#34A853" />
          <stop offset="100%" stopColor="#FBBC05" />
        </linearGradient>
      </defs>
    </svg>
  );
};
