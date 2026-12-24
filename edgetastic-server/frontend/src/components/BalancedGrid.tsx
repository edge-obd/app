import React from 'react';

interface BalancedGridProps {
  children: React.ReactNode;
  preferredCols?: 2 | 3;
  gap?: number;
  className?: string;
  style?: React.CSSProperties;
}

/**
 * 6-column CSS grid that mathematically eliminates orphan single-box rows
 * and trailing empty column gaps for every item count N >= 2:
 *
 * - preferredCols = 3:
 *     N % 3 === 0  -> all span 2 (3 per row)
 *     N % 3 === 2  -> head span 2 (3 per row), last 2 span 3 (50/50 row)
 *     N % 3 === 1  -> head span 2 (3 per row), last 4 span 3 (2+2 rows)
 * - preferredCols = 2:
 *     N % 2 === 0  -> all span 3 (2 per row)
 *     N % 2 === 1  -> head span 3 (2 per row), last 3 span 2 (33/33/33 row)
 * - N === 1       -> span 6 (full width)
 */
export default function BalancedGrid({
  children,
  preferredCols = 2,
  gap = 14,
  className = '',
  style,
}: BalancedGridProps) {
  const items = React.Children.toArray(children);
  const n = items.length;

  const getSpan = (index: number): number => {
    if (n <= 1) return 6;
    if (preferredCols === 3) {
      const rem = n % 3;
      if (rem === 0) return 2;
      if (rem === 2) return index >= n - 2 ? 3 : 2;
      // rem === 1 (n >= 4): turn trailing 4 items into two 50/50 rows
      return index >= n - 4 ? 3 : 2;
    }
    // preferredCols === 2
    if (n % 2 === 0) return 3;
    // odd n >= 3: turn trailing 3 items into one even 33/33/33 row
    return index >= n - 3 ? 2 : 3;
  };

  return (
    <div
      className={`balanced-grid ${className}`.trim()}
      style={{ gap, ...style }}
    >
      {items.map((child, idx) => (
        <div
          key={React.isValidElement(child) && child.key != null ? String(child.key) : idx}
          className="balanced-cell"
          style={{ gridColumn: `span ${getSpan(idx)}` }}
        >
          {child}
        </div>
      ))}
    </div>
  );
}
