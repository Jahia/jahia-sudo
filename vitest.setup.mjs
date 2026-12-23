import {afterEach} from 'vitest';
import {cleanup} from '@testing-library/react';
import '@testing-library/jest-dom/vitest';
import i18next from 'i18next';
import {initReactI18next} from 'react-i18next';
import en from './src/main/resources/javascript/locales/en.json';

// Testing Library's automatic per-test cleanup only self-registers when it detects globalThis
// afterEach (e.g. vitest's `test.globals: true`). This project imports test globals explicitly
// instead, so unmount every rendered tree by hand.
afterEach(cleanup);

// The tests read the real English texts: they check what a user reads and what a screen reader
// announces, and a missing key shows up as a failure.
await i18next.use(initReactI18next).init({
    lng: 'en',
    fallbackLng: false,
    ns: ['jahia-sudo'],
    defaultNS: 'jahia-sudo',
    resources: {en: {'jahia-sudo': en}},
    interpolation: {escapeValue: false},
    showSupportNotice: false
});
