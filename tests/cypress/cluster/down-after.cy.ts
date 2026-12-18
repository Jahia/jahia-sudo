import {fileOn, PROCESSING, waitForSettingsOn} from './utils/cluster';
import {KEPT_ACROSS_RESTARTS, SAVED_WHILE_DOWN} from './utils/markers';
import {expectOneMail} from './utils/mails';

/** The change was made in the phase before, a few minutes ago at most. */
const SINCE_THE_PHASE_BEFORE_MS = 30 * 60 * 1000;

// The script ci.startup.cluster.sh starts the processing node again before this phase.
describe('Sudo in a cluster - the processing node after a change made while it was stopped', () => {
    it('reads the change at its start, and mails it once', () => {
        waitForSettingsOn(
            PROCESSING,
            settings => settings.durationSeconds === SAVED_WHILE_DOWN.durationSeconds,
            'the change made while it was stopped'
        );
        fileOn(PROCESSING).then(values =>
            expect(values['elevation.durationSeconds']).to.eq(String(SAVED_WHILE_DOWN.durationSeconds))
        );

        // The node tells it with its snapshot when its file changed before the module started, or as a
        // change of the file when Cellar brings it afterwards: one mail either way.
        expectOneMail(Date.now() - SINCE_THE_PHASE_BEFORE_MS, [
            `- elevation.durationSeconds: ${KEPT_ACROSS_RESTARTS.durationSeconds} -> ${SAVED_WHILE_DOWN.durationSeconds}`,
            'author unknown'
        ]);
    });
});
