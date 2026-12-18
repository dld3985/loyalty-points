package com.loyaltypoints.api.model;

import com.loyaltypoints.service.Results.ProgramResult;
import java.util.List;

/**
 * The program this deployment runs, for whoever presents it: nothing a front end shows about
 * the program needs to be written into the front end. Schema {@code Program}.
 */
public record ProgramResponse(String name, String currency, Earning earning, Expiry expiry, Tiers tiers) {

    public record Earning(long pointsPerUnit, String rule) {}

    public record Expiry(String policy, String zone, String monthEndRule, String policyChangeMode) {}

    /** {@code levels} is empty for a program without tiers. */
    public record Tiers(int windowMonths, List<Level> levels) {}

    public record Level(String name, long minimumPoints) {}

    public static ProgramResponse from(ProgramResult program) {
        return new ProgramResponse(
                program.name(),
                program.currency(),
                new Earning(program.pointsPerUnit(), program.earnRule()),
                new Expiry(
                        program.expiryPolicy(),
                        program.expiryZone(),
                        program.monthEndRule(),
                        program.policyChangeMode()),
                new Tiers(
                        program.tierWindowMonths(),
                        program.tiers().stream()
                                .map(level -> new Level(level.name(), level.minimumPoints()))
                                .toList()));
    }
}
