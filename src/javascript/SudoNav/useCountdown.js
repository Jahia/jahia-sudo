import {useEffect, useRef, useState} from 'react';
import {MILLIS_PER_SECOND} from './sudo.constants';
import {millisUntilTheNextMinute, minutesLeft} from './sudo.time';

/**
 * Counts down the time of an elevation, in minutes. The value changes once a minute at most, so
 * the text that shows it, and the accessible name that holds it, do not change every second.
 *
 * The count belongs to the remaining time it started from. Until the timer has run once for a new
 * remaining time, the value comes from that time, so the first render never shows 0.
 *
 * @param {{isActive: boolean, remainingSeconds: number, onExpire: function}} options
 *        onExpire runs once, when the time is over
 * @returns {number} the minutes left; 0 when the countdown is not active or is over
 */
export const useCountdown = ({isActive, remainingSeconds, onExpire}) => {
    const source = isActive ? remainingSeconds : null;
    const [count, setCount] = useState({source: null, minutes: 0});
    const expire = useRef(onExpire);
    expire.current = onExpire;

    useEffect(() => {
        if (source === null) {
            return undefined;
        }

        const deadline = Date.now() + (source * MILLIS_PER_SECOND);
        let timer = null;
        const tick = () => {
            const left = deadline - Date.now();
            const current = minutesLeft(left);
            setCount({source, minutes: current});
            if (current === 0) {
                expire.current();
                return;
            }

            timer = setTimeout(tick, millisUntilTheNextMinute(left));
        };

        tick();
        return () => clearTimeout(timer);
    }, [source]);

    if (source === null) {
        return 0;
    }

    return count.source === source ? count.minutes : minutesLeft(source * MILLIS_PER_SECOND);
};
