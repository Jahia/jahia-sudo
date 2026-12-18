import {useCallback, useEffect, useRef, useState} from 'react';
import {useHistory} from 'react-router-dom';

const askBeforeUnload = event => {
    event.preventDefault();
    // Older browsers show their own question only when returnValue is set.
    event.returnValue = '';
};

/**
 * While the form has changes that are not saved, a move to another page of Jahia waits for the
 * answer of the user, and the browser asks before it closes or reloads the page.
 *
 * @param {boolean} isChanged true while the form has changes that are not saved
 * @returns {{isAsking: boolean, stay: function(): void, leave: function(): void}}
 */
export const useLeavePrompt = isChanged => {
    const history = useHistory();
    const [target, setTarget] = useState(null);
    const unblock = useRef(null);

    useEffect(() => {
        if (!isChanged) {
            return undefined;
        }

        window.addEventListener('beforeunload', askBeforeUnload);
        if (history) {
            unblock.current = history.block(location => {
                setTarget(location);
                return false;
            });
        }

        return () => {
            window.removeEventListener('beforeunload', askBeforeUnload);
            if (unblock.current) {
                unblock.current();
                unblock.current = null;
            }
        };
    }, [isChanged, history]);

    const stay = useCallback(() => setTarget(null), []);

    const leave = useCallback(() => {
        const location = target;
        setTarget(null);
        window.removeEventListener('beforeunload', askBeforeUnload);
        if (unblock.current) {
            unblock.current();
            unblock.current = null;
        }

        if (history && location) {
            history.push(location);
        }
    }, [history, target]);

    return {isAsking: Boolean(target), stay, leave};
};
