import js from '@eslint/js'
import reactHooks from 'eslint-plugin-react-hooks'
import tseslint from 'typescript-eslint'

/**
 * Règles de lint du front de l'éditeur.
 *
 * `react-hooks/rules-of-hooks` est la raison d'être de ce fichier : les deux plantages React #310
 * de ce chantier venaient d'un hook placé après un retour anticipé, et le compilateur TypeScript ne
 * peut pas les voir. Ils sont donc des erreurs, pas des avertissements.
 */
export default tseslint.config(
  { ignores: ['dist', 'node_modules'] },
  js.configs.recommended,
  ...tseslint.configs.recommended,
  {
    files: ['**/*.{ts,tsx}'],
    plugins: { 'react-hooks': reactHooks },
    rules: {
      'react-hooks/rules-of-hooks': 'error',
      'react-hooks/exhaustive-deps': 'warn',
      // Le round-trip lossless manipule des entrées Typewriter non typées : `any` y est la
      // description honnête d'une donnée dont seule une partie est connue.
      '@typescript-eslint/no-explicit-any': 'off',
      '@typescript-eslint/no-unused-vars': ['error', { argsIgnorePattern: '^_' }],
    },
  },
)
