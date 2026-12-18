import {BROWSING, fileOn, PROCESSING, settingsOn} from './utils/cluster';
import {KEPT_ACROSS_RESTARTS} from './utils/markers';

// The script ci.startup.cluster.sh runs this phase after the restart of the browsing node, then
// again after the restart of the processing node: the values that restart-before saved must still be there.
describe('Sudo in a cluster - the settings after the restart of a node', () => {
    [PROCESSING, BROWSING].forEach(node => {
        it(`keeps on the ${node.label} the values saved before the restart`, () => {
            settingsOn(node).then(settings => {
                expect(settings.durationSeconds, 'duration that the module reads').to.eq(
                    KEPT_ACROSS_RESTARTS.durationSeconds
                );
                expect(settings.attemptWindowSeconds, 'window that the module reads').to.eq(
                    KEPT_ACROSS_RESTARTS.attemptWindowSeconds
                );
            });
            fileOn(node).then(values => {
                expect(values['elevation.durationSeconds'], 'duration in the file').to.eq(
                    String(KEPT_ACROSS_RESTARTS.durationSeconds)
                );
                expect(values['elevation.attemptWindowSeconds'], 'window in the file').to.eq(
                    String(KEPT_ACROSS_RESTARTS.attemptWindowSeconds)
                );
            });
        });
    });

    it('gives the same revision on both nodes', () => {
        settingsOn(PROCESSING).then(processing =>
            settingsOn(BROWSING).then(browsing => expect(browsing.revision).to.eq(processing.revision))
        );
    });
});
