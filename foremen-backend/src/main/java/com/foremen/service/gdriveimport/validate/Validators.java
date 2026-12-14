package com.foremen.service.gdriveimport.validate;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import org.springframework.stereotype.Component;

import java.util.List;

/** FOR-05-04b - the validator registry; the orchestrator (task 3.7) asks for the ones a group owns. */
@Component
public class Validators {

    private final List<Validator> all;

    public Validators(List<Validator> all) {
        this.all = List.copyOf(all);
    }

    public List<Validator> all() {
        return all;
    }

    public List<Validator> ownedBy(ParseGroup group) {
        return all.stream().filter(v -> v.ownerGroup() == group).toList();
    }

    public List<ValidationResult> run(ParseGroup group, ValidationContext ctx) {
        return ownedBy(group).stream().map(v -> v.validate(ctx)).toList();
    }

    /**
     * The distinct groups to hand to the AI: the re-parse groups of the FAILed validators that have
     * one; empty when nothing failed or no failure can be re-parsed.
     */
    public List<ParseGroup> reparseGroups(List<ValidationResult> results) {
        return results.stream()
                .filter(ValidationResult::failed)
                .map(r -> all.stream().filter(v -> v.code().equals(r.code())).findFirst()
                        .map(Validator::reparseGroup).orElse(null))
                .filter(g -> g != null)
                .distinct()
                .toList();
    }
}
