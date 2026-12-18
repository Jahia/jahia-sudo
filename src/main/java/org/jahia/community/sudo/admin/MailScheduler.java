package org.jahia.community.sudo.admin;

import java.util.concurrent.RejectedExecutionException;

/**
 * Runs the sending of a mail later, on a thread that is not the thread of a request.
 */
@FunctionalInterface
interface MailScheduler {

    /**
     * @param task        the sending of the mail
     * @param delayMillis how long to wait first, so that the changes of a burst share one mail
     * @throws RejectedExecutionException when the module stops
     */
    void schedule(Runnable task, long delayMillis);
}
