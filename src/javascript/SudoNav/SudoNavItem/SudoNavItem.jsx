import React, {useCallback, useMemo, useState} from 'react';
import PropTypes from 'prop-types';
import {useQuery} from '@apollo/client';
import {SudoStateQuery} from '../SudoNav.gql';
import {usableTargets} from '../sudo.targets';
import {reloadPage} from '../sudo.page';
import {useCountdown} from '../useCountdown';
import ElevateDialog from '../ElevateDialog/ElevateDialog';
import ElevatedDialog from '../ElevatedDialog/ElevatedDialog';
import NavEntry from './NavEntry';
import EndingNotice from './EndingNotice';

/**
 * The entry of the module in the navigation bar. It shows only to a user that can use it: a rule
 * names the user, with a proof that the server can check, or the session is elevated. It shows
 * nothing while the state is unknown, and nothing if the server does not answer.
 *
 * The navigation group of jahia-ui-root gives each entry a `role` named after its key. The entry
 * is a button, so that role is left out; the other props of the group go to the item.
 */
const SudoNavItem = ({role, ...groupProps}) => {
    const {data, refetch} = useQuery(SudoStateQuery, {fetchPolicy: 'network-only'});
    const [isOpen, setOpen] = useState(false);
    const sudo = data && data.sudo;
    const status = sudo && sudo.status;
    const isElevated = Boolean(status && status.elevated);
    const targets = useMemo(() => usableTargets(sudo && sudo.targets), [sudo]);

    // The time is over: the session is not elevated any more. Read the state again, then build
    // the whole interface again for the real user. The dialogs and a notice in the last minute
    // say in advance that the page reloads.
    const onExpire = useCallback(() => {
        Promise.resolve(refetch()).catch(() => null).finally(reloadPage);
    }, [refetch]);
    const minutes = useCountdown({isActive: isElevated, remainingSeconds: isElevated ? status.remainingSeconds : 0, onExpire});

    if (!status || (!isElevated && targets.length === 0)) {
        return null;
    }

    const close = () => setOpen(false);
    return (
        <>
            <NavEntry {...groupProps}
                      isElevated={isElevated}
                      targetUser={isElevated ? status.targetUser : null}
                      minutes={minutes}
                      isExpanded={isOpen}
                      onOpen={() => setOpen(true)}/>
            {isElevated && <EndingNotice minutes={minutes}/>}
            {isElevated ? (
                <ElevatedDialog isOpen={isOpen}
                                realUser={status.realUser}
                                targetUser={status.targetUser}
                                minutesLeft={minutes}
                                onClose={close}/>
            ) : (
                <ElevateDialog isOpen={isOpen} targets={targets} onClose={close}/>
            )}
        </>
    );
};

SudoNavItem.propTypes = {
    // The role that the navigation group gives, left out on purpose: see above.
    role: PropTypes.string
};

export default SudoNavItem;
