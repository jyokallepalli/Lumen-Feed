package io.jyothirmai.clearfeed.workflow;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * A named list of steps that run one after another. {@code onFailure} is called (with the run's subject and
 * the error) when a step has used up its tries; like a step, it may be called twice, so keep it repeatable.
 */
public final class Workflow {
    private final String name;
    private final List<Step> steps;
    private final BiConsumer<String, String> onFailure;

    private Workflow(String name, List<Step> steps, BiConsumer<String, String> onFailure) {
        if (name == null || name.isBlank() || name.length() > 60) {
            throw new IllegalArgumentException("A workflow needs a name of 1 to 60 characters");
        }
        if (steps.isEmpty()) {
            throw new IllegalArgumentException("A workflow needs at least one step");
        }
        Set<String> seen = new HashSet<>();
        for (Step step : steps) {
            if (!seen.add(step.name())) {
                throw new IllegalArgumentException("Two steps are called " + step.name());
            }
        }
        this.name = name;
        this.steps = List.copyOf(steps);
        this.onFailure = onFailure;
    }

    public String name() {
        return name;
    }

    public List<Step> steps() {
        return steps;
    }

    public void failed(String subject, String error) {
        onFailure.accept(subject, error);
    }

    public static Builder named(String name) {
        return new Builder(name);
    }

    public static final class Builder {
        private final String name;
        private final List<Step> steps = new ArrayList<>();
        private BiConsumer<String, String> onFailure = (subject, error) -> { };

        private Builder(String name) {
            this.name = name;
        }

        public Builder step(String stepName, Retry retry, Duration timeout, StepHandler handler) {
            steps.add(new Step(stepName, handler, retry, timeout));
            return this;
        }

        public Builder onFailure(BiConsumer<String, String> handler) {
            this.onFailure = handler;
            return this;
        }

        public Workflow build() {
            return new Workflow(name, steps, onFailure);
        }
    }
}
