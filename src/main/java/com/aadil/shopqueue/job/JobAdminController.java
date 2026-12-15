package com.aadil.shopqueue.job;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** For humans operating the queue. Requires the ADMIN role (everything under /api/admin does). */
@RestController
@RequestMapping("/api/admin/jobs")
public class JobAdminController {

    private final JobService service;

    public JobAdminController(JobService service) {
        this.service = service;
    }

    /** E.g. {@code ?status=FAILED&type=CHARGE_PAYMENT}. Newest activity first. */
    @GetMapping
    public List<JobResponse> list(@RequestParam(required = false) JobStatus status,
                                  @RequestParam(required = false) @Size(max = 100) String type,
                                  @RequestParam(required = false) @Min(1) @Max(200) Integer limit) {
        return service.list(status, type, limit);
    }

    /** Puts a FAILED job back in the queue with a fresh set of attempts. 409 if it isn't FAILED. */
    @PostMapping("/{id}/retry")
    public JobResponse retry(@PathVariable UUID id) {
        return service.retry(id);
    }
}
