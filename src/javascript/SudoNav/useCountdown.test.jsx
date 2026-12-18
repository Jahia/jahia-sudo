import {describe, it, expect, vi, beforeEach, afterEach} from 'vitest';
import {act, renderHook} from '@testing-library/react';
import {useCountdown} from './useCountdown';

const MINUTE = 60000;

describe('useCountdown', () => {
    beforeEach(() => {
        vi.useFakeTimers();
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    it('gives the minutes left, and changes them once a minute only', () => {
        const onExpire = vi.fn();
        const {result} = renderHook(() => useCountdown({isActive: true, remainingSeconds: 150, onExpire}));
        expect(result.current).toBe(3);

        act(() => {
            vi.advanceTimersByTime(29000);
        });
        expect(result.current).toBe(3);

        act(() => {
            vi.advanceTimersByTime(1000);
        });
        expect(result.current).toBe(2);

        act(() => {
            vi.advanceTimersByTime(MINUTE - 1);
        });
        expect(result.current).toBe(2);
        expect(onExpire).not.toHaveBeenCalled();
    });

    it('gives the minutes of a new elevation from the first render', () => {
        const rendered = [];
        const {rerender} = renderHook(
            props => {
                const minutes = useCountdown({...props, onExpire: vi.fn()});
                rendered.push(minutes);
                return minutes;
            },
            {initialProps: {isActive: false, remainingSeconds: 0}}
        );
        expect(rendered).toEqual([0]);

        rerender({isActive: true, remainingSeconds: 840});

        expect(rendered.slice(1)).not.toContain(0);
        expect(rendered.at(-1)).toBe(14);
    });

    it('calls onExpire once, when the time is over', () => {
        const onExpire = vi.fn();
        const {result} = renderHook(() => useCountdown({isActive: true, remainingSeconds: 90, onExpire}));

        act(() => {
            vi.advanceTimersByTime(90000);
        });

        expect(result.current).toBe(0);
        expect(onExpire).toHaveBeenCalledTimes(1);
        act(() => {
            vi.advanceTimersByTime(10 * MINUTE);
        });
        expect(onExpire).toHaveBeenCalledTimes(1);
    });

    it('calls onExpire at once for an elevation that has no time left', () => {
        const onExpire = vi.fn();
        renderHook(() => useCountdown({isActive: true, remainingSeconds: 0, onExpire}));

        expect(onExpire).toHaveBeenCalledTimes(1);
    });

    it('does nothing for a session that is not elevated', () => {
        const onExpire = vi.fn();
        const {result} = renderHook(() => useCountdown({isActive: false, remainingSeconds: 0, onExpire}));

        act(() => {
            vi.advanceTimersByTime(10 * MINUTE);
        });

        expect(result.current).toBe(0);
        expect(onExpire).not.toHaveBeenCalled();
        expect(vi.getTimerCount()).toBe(0);
    });

    it('stops its timer when the component goes away', () => {
        const {unmount} = renderHook(() => useCountdown({isActive: true, remainingSeconds: 600, onExpire: vi.fn()}));

        unmount();

        expect(vi.getTimerCount()).toBe(0);
    });
});
