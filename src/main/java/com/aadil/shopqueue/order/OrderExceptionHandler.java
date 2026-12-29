package com.aadil.shopqueue.order;

import com.aadil.shopqueue.catalog.OutOfStockException;
import com.aadil.shopqueue.catalog.ProductNotFoundException;
import com.aadil.shopqueue.client.JobQueueClientException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(basePackageClasses = OrderController.class)
class OrderExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(OrderExceptionHandler.class);

    @ExceptionHandler(OrderNotFoundException.class)
    ProblemDetail notFound(OrderNotFoundException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    /** The order names a product that doesn't exist or is archived: the request itself is wrong. */
    @ExceptionHandler(ProductNotFoundException.class)
    ProblemDetail unknownProduct(ProductNotFoundException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
    }

    @ExceptionHandler(OutOfStockException.class)
    ProblemDetail outOfStock(OutOfStockException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    /** Lost the race for stock on every attempt. Rare (see InventoryService.MAX_ATTEMPTS); retrying is safe. */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    ProblemDetail stockContention(OptimisticLockingFailureException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "Stock for this product is changing too fast right now; please try again");
    }

    @ExceptionHandler(IdempotencyKeyReusedException.class)
    ProblemDetail keyReused(IdempotencyKeyReusedException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
    }

    /** The queue is down or rejected the job; nothing was saved, so the caller can just retry. */
    @ExceptionHandler(JobQueueClientException.class)
    ProblemDetail queueUnavailable(JobQueueClientException e) {
        log.error("Could not enqueue order job", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "Could not accept the order right now; please try again");
    }
}
