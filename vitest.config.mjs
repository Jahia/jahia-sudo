import {defineConfig} from 'vitest/config';

export default defineConfig({
    test: {
        // jsdom gives the admin screens a real DOM to render into and interact with
        // via Testing Library (clicks, form fields, roles).
        environment: 'jsdom',
        include: ['src/javascript/**/*.test.{js,jsx}'],
        setupFiles: ['./vitest.setup.mjs'],
        // The report is written on every run, so the `yarn test` that Maven starts produces it.
        // SonarQube reads target/coverage/lcov.info (sonar.javascript.lcov.reportPaths in pom.xml).
        coverage: {
            enabled: true,
            provider: 'v8',
            reporter: ['lcov', 'text-summary'],
            reportsDirectory: 'target/coverage',
            // Every source file is listed, also those that no test imports (0 % instead of absent).
            include: ['src/javascript/**'],
            exclude: ['src/javascript/**/*.test.{js,jsx}', 'src/javascript/testing/**']
        }
    }
});
