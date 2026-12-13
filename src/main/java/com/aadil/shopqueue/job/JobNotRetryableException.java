package com.aadil.shopqueue.job;

import java.util.UUID;

/** Only FAILED jobs can be retried by hand; anything else is still in the queue's hands or done. */
public class JobNotRetryableException extends RuntimeException {

    public JobNotRetryableException(UUID id, JobStatus status) {
        super("Job " + id + " is " + status + "; only FAILED jobs can be retried");
    }
}
