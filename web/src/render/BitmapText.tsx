import { Fragment, useMemo } from 'react'
import type { CSSProperties } from 'react'
import type { AssetRegistry } from '../assets/assetRegistry'
import { layoutTitle } from './TitleRenderer'
import { useTitleFont } from './useTitleFont'

/** Height of a line of the vanilla font, in GUI pixels. */
const LINE_HEIGHT = 8

interface BitmapTextProps {
  text: string
  registry: AssetRegistry
  /** Color of the runs that name none (MiniMessage tags still win). */
  color: string
  /** Color of the 1 px shadow the client draws under a letter; none when omitted. */
  shadow?: string
  /** Where the text sits in a box of [boxWidth]; the text keeps its own width when no box is given. */
  align?: 'left' | 'center' | 'right'
  boxWidth?: number
}

/**
 * Text drawn the way the client draws a title: letter by letter from the font sheets, each at the
 * position `VANILLA_ADVANCES` gives, never from a system font. Each `\n` starts a new line.
 *
 * shortcut: each line is parsed alone, so a tag left open does not carry onto the next line; upgrade
 * if multi-line layer texts need styles that span lines.
 */
export function BitmapText({ text, registry, color, shadow, align = 'left', boxWidth }: BitmapTextProps) {
  const font = useTitleFont()
  const lines = useMemo(
    () => text.split('\n').map((line) => layoutTitle(line, registry, undefined, font, color)),
    [text, registry, font, color],
  )
  const width = boxWidth ?? Math.max(0, ...lines.map((line) => line.advance))
  const root: CSSProperties = {
    display: 'block',
    position: 'relative',
    width,
    height: lines.length * LINE_HEIGHT,
    pointerEvents: 'none',
    filter: shadow ? `drop-shadow(1px 1px 0 ${shadow})` : undefined,
  }

  return (
    <span className="bitmap-text" style={root}>
      {lines.map((line, row) => (
        <span key={row} style={{ position: 'absolute', left: alignedLeft(align, width, line.advance), top: row * LINE_HEIGHT, height: LINE_HEIGHT }}>
          {line.placed.map((item) => (
            <Fragment key={item.key}>{item.node}</Fragment>
          ))}
        </span>
      ))}
    </span>
  )
}

function alignedLeft(align: 'left' | 'center' | 'right', boxWidth: number, advance: number): number {
  if (align === 'center') return Math.round((boxWidth - advance) / 2)
  return align === 'right' ? boxWidth - advance : 0
}
