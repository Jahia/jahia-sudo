import {useCallback, useRef, useState} from 'react';
import {useMutation} from '@apollo/client';
import {errorKeyFor, GENERIC_ERROR_KEY} from './sudo.errors';
import {reloadPage} from './sudo.page';

/** What submit gives back. */
export const OUTCOME = Object.freeze({DONE: 'done', FAILED: 'failed', BUSY: 'busy'});

/**
 * Runs a mutation of the module (elevate or drop). On success, the page reloads, so that the whole
 * interface is built again for the account that the session acts as now. On failure, it gives
 * the key of the message to show.
 *
 * The mutation never writes to the Apollo cache, and its variables live only in the request.
 *
 * @param {object} mutation the GraphQL document
 * @param {function(object): ({success: boolean, error: string}|undefined)} readResult reads the
 *        result of the operation in the data of the answer; a constant function
 * @returns {{isLoading: boolean, errorKey: string|null, attempt: number,
 *            submit: function(object): Promise<string>, reset: function(): void}}
 *          attempt grows at each failure, so that the same message is announced again; submit
 *          gives OUTCOME.BUSY, and sends nothing, while a call runs
 */
export const useSudoAction = (mutation, readResult) => {
    const [run] = useMutation(mutation, {fetchPolicy: 'no-cache'});
    const [state, setState] = useState({isLoading: false, errorKey: null, attempt: 0});
    const inFlight = useRef(false);

    const submit = useCallback(async variables => {
        if (inFlight.current) {
            return OUTCOME.BUSY;
        }

        inFlight.current = true;
        setState(previous => ({...previous, isLoading: true}));
        let errorKey;
        try {
            const {data} = await run({variables});
            const result = readResult(data);
            if (result && result.success) {
                // Stays busy until the page reloads: a second call would make no sense.
                reloadPage();
                return OUTCOME.DONE;
            }

            errorKey = errorKeyFor(result && result.error);
        } catch {
            errorKey = GENERIC_ERROR_KEY;
        }

        inFlight.current = false;
        setState(previous => ({isLoading: false, errorKey, attempt: previous.attempt + 1}));
        return OUTCOME.FAILED;
    }, [run, readResult]);

    /** Forgets the last error, when the question changes. */
    const reset = useCallback(() => setState(previous => ({...previous, errorKey: null})), []);

    return {...state, submit, reset};
};
