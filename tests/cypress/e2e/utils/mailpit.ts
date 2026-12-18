/**
 * Reads the mails that Jahia sent, through the API of the Mailpit container of the stack.
 *
 * Other specs change the configuration of the module too, and each change can send a mail: a
 * spec never counts the mails of the mailbox. It looks for a mail by its content, among the
 * mails that arrived after a time that it noted.
 */

export interface Mail {
    id: string;
    subject: string;
    to: string[];
    text: string;
}

interface MailSummary {
    ID: string;
    Created: string;
}

interface MailDetail {
    Subject: string;
    To: Array<{Address: string}>;
    Text: string;
}

/** Each mail of the module has this subject. */
export const CHANGE_SUBJECT = 'Jahia: the configuration of the Sudo module changed';
/** The address that the stack gives to the administrator of Jahia (assets/setup-mail.groovy). */
export const ADMINISTRATOR = 'administrator@sudo-e2e.localhost';

/** The clocks of the containers can differ a little: a mail may look a bit older than the change. */
const CLOCK_MARGIN_MS = 5000;
const POLL_MS = 1000;
const PAGE_SIZE = 100;
/** A mail leaves a few seconds after the change, so that the changes of a burst share it. */
export const MAIL_PATIENCE_MS = 45000;

const mailpitUrl = (): string => {
    const url = Cypress.env('MAILPIT_URL') as string | undefined;
    expect(url, 'address of Mailpit (CYPRESS_MAILPIT_URL)').to.be.a('string').and.not.be.empty;
    return url;
};

/** @returns the time of the server of the specs, to look for the mails that come after it */
export const now = (): Cypress.Chainable<number> => cy.then(() => Date.now());

/** @returns every mail of the module that arrived after the time, oldest first */
export const mailsSince = (since: number): Cypress.Chainable<Mail[]> =>
    cy.request<{messages: MailSummary[]}>(`${mailpitUrl()}/api/v1/messages?limit=${PAGE_SIZE}`).then(response => {
        const recent = response.body.messages
            .filter(summary => Date.parse(summary.Created) >= since - CLOCK_MARGIN_MS)
            .reverse();
        const mails: Mail[] = [];
        recent.forEach(summary => {
            cy.request<MailDetail>(`${mailpitUrl()}/api/v1/message/${summary.ID}`).then(detail => {
                mails.push({
                    id: summary.ID,
                    subject: detail.body.Subject,
                    to: (detail.body.To ?? []).map(address => address.Address),
                    text: detail.body.Text
                });
            });
        });
        return cy.then(() => mails.filter(mail => mail.subject === CHANGE_SUBJECT));
    });

/** @returns the first mail of the module after the time that holds every text */
export const waitForMail = (
    since: number,
    texts: string[],
    patienceMs: number = MAIL_PATIENCE_MS
): Cypress.Chainable<Mail> => {
    const deadline = Date.now() + patienceMs;
    const attempt = (): Cypress.Chainable<Mail> =>
        mailsSince(since).then(mails => {
            const found = mails.find(mail => texts.every(text => mail.text.includes(text)));
            if (found) {
                return cy.wrap(found, {log: false});
            }

            if (Date.now() > deadline) {
                throw new Error(`No mail holds ${JSON.stringify(texts)} after ${patienceMs} ms`);
            }

            // Mailpit has no event that Cypress could wait for: the spec asks it again a bit later.
            // eslint-disable-next-line cypress/no-unnecessary-waiting
            cy.wait(POLL_MS, {log: false});
            return attempt();
        });
    return attempt();
};

/** Waits as long as a mail could take, then checks that no mail of the module holds every text. */
export const expectNoMail = (since: number, texts: string[], waitMs: number = MAIL_PATIENCE_MS / 3): void => {
    cy.wait(waitMs);
    mailsSince(since).then(mails => {
        const found = mails.filter(mail => texts.every(text => mail.text.includes(text)));
        expect(
            found.map(mail => mail.text),
            `mails that hold ${JSON.stringify(texts)}`
        ).to.deep.eq([]);
    });
};
