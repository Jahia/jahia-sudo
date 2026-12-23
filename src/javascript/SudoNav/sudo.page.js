/**
 * Reloads the whole interface: after an elevation starts or ends, every part of Jahia must be
 * built again for the account that the session now acts as.
 */
export const reloadPage = () => {
    globalThis.location.reload();
};
