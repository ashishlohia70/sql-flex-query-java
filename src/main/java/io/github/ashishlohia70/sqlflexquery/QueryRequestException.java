package io.github.ashishlohia70.sqlflexquery;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.stream.Collectors;

/**
 * A {@link QueryRequest} the definition can't accept, with every problem found. Map it to HTTP 400;
 * {@link #problems()} gives a path and message for each, e.g.
 * {@code where[1].key: unknown key "salary"}. Client text in messages is shortened.
 */
public final class QueryRequestException extends IllegalArgumentException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * One problem.
     *
     * @param path    where in the request, e.g. {@code select[2]}, {@code where[0].value} or {@code size}
     * @param message what is wrong
     */
    public record Problem(String path, String message) implements Serializable {
        @Override
        public String toString() {
            return path + ": " + message;
        }
    }

    private final Problem[] problems;

    QueryRequestException(List<Problem> problems) {
        super("Invalid query request: " + problems.stream().map(Problem::toString).collect(Collectors.joining("; ")));
        this.problems = problems.toArray(new Problem[0]);
    }

    /** Every problem, in request order. */
    public List<Problem> problems() {
        return List.of(problems);
    }
}
