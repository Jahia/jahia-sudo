/*
 * The texts of an error or a warning of the module. The server sends a code and an English
 * message: the page shows the text of the code in the language of the user, with the message of
 * the server as a detail, since it names the value that is wrong.
 */

/** @returns {string} the text of an error of a field */
export const errorText = (t, error) => {
    const text = t(`settings.errors.${error.code}`, {defaultValue: ''});
    if (!text) {
        return error.message || t('settings.errors.generic');
    }

    return error.message ? t('settings.errors.withDetail', {text, detail: error.message}) : text;
};

/** @returns {string} the label of a key of the configuration, for a warning or the summary */
export const keyLabel = (t, key) => t(`settings.keys.${key.replaceAll('.', '_')}`, {defaultValue: key});
