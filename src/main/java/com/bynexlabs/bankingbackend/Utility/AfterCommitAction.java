package com.bynexlabs.bankingbackend.Utility;

import org.springframework.transaction.support.TransactionSynchronization;

/**
 * Runs a piece of work once the current database transaction has committed, for things outside
 * the database (publishing a message, deleting a stored file). Register it with
 * TransactionSynchronizationManager.registerSynchronization. If the transaction rolls back, the
 * work never runs.
 */
public class AfterCommitAction implements TransactionSynchronization {

    private final Runnable action;

    public AfterCommitAction(Runnable action) {
        this.action = action;
    }

    @Override
    public void afterCommit() {
        action.run();
    }
}
