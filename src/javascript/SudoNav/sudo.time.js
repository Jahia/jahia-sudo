import {MILLIS_PER_SECOND, SECONDS_PER_MINUTE} from './sudo.constants';

const MILLIS_PER_MINUTE = SECONDS_PER_MINUTE * MILLIS_PER_SECOND;

/**
 * @param {number} remainingMillis time left
 * @returns {number} the minutes left, a started minute counting as one; 0 once the time is over
 */
export const minutesLeft = remainingMillis => (remainingMillis > 0 ? Math.ceil(remainingMillis / MILLIS_PER_MINUTE) : 0);

/**
 * @param {number} remainingMillis time left, more than 0
 * @returns {number} the time until the number of minutes left changes
 */
export const millisUntilTheNextMinute = remainingMillis =>
    remainingMillis - ((minutesLeft(remainingMillis) - 1) * MILLIS_PER_MINUTE);
