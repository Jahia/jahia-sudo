import {registry} from '@jahia/ui-extender';
import i18next from 'i18next';
import register from './JahiaSudo.register';
import {I18N_NAMESPACE} from './SudoNav/sudo.constants';

export default function initJahiaSudo() {
    registry.add('callback', 'jahia-sudo', {
        targets: ['jahiaApp-init:99'],
        callback: async () => {
            await i18next.loadNamespaces(I18N_NAMESPACE);
            register();
        }
    });
}
