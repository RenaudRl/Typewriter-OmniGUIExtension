// The front ships no @types/node. Only `states.threeValued.test.ts` reads a file by path (`OMNIGUI_STATE_CASES`).
declare module 'node:fs' {
  export function readFileSync(path: string, encoding: 'utf8'): string
}
