package com.loyaltypoints.api;

import com.loyaltypoints.api.model.ProgramResponse;
import com.loyaltypoints.api.model.RewardListResponse;
import com.loyaltypoints.service.ProgramService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What the program is and what it offers: the same for every customer, and only ever read.
 *
 * <p>TODO(program-admin-api): operations that change the program. They need the program held
 * in tables instead of its file, tier rules read on each request and not once at start, a
 * database role allowed to write them, and authentication first: such an operation changes
 * what every customer's points are worth.
 */
@RestController
@RequestMapping(path = ApiRoutes.BASE, produces = MediaType.APPLICATION_JSON_VALUE)
public class ProgramController {

    private final ProgramService program;

    public ProgramController(ProgramService program) {
        this.program = program;
    }

    @GetMapping("/program")
    public ProgramResponse program() {
        return ProgramResponse.from(program.program());
    }

    @GetMapping("/rewards")
    public RewardListResponse rewards() {
        return RewardListResponse.from(program.rewards());
    }
}
