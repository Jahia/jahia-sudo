/** Mails in a cluster: every node may send one, and the specs check that one node only does. */
import {MAIL_PATIENCE_MS, mailsSince, waitForMail} from '../../e2e/utils/mailpit';

/**
 * Waits for the mail that holds every text, then waits as long as a second mail could take, and
 * checks that it was the only one.
 *
 * @returns the text of the mail
 */
export const expectOneMail = (since: number, texts: string[]): Cypress.Chainable<string> =>
    waitForMail(since, texts).then(() => {
        // A second node would mail at the same time: the spec gives it the time that a mail takes.
        cy.wait(MAIL_PATIENCE_MS / 3);
        return mailsSince(since).then(mails => {
            const found = mails.filter(mail => texts.every(text => mail.text.includes(text)));
            expect(found.length, `mails that hold ${JSON.stringify(texts)}`).to.eq(1);
            return found[0].text;
        });
    });
