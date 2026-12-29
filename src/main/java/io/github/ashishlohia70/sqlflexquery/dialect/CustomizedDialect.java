package io.github.ashishlohia70.sqlflexquery.dialect;

import java.util.List;

/** A dialect with its placeholder style and/or identifier case overridden. Everything else is delegated. */
final class CustomizedDialect implements Dialect {

    private final Dialect delegate;
    private final PlaceholderStyle placeholderStyle;
    private final IdentifierCase identifierCase;

    private CustomizedDialect(Dialect delegate, PlaceholderStyle placeholderStyle, IdentifierCase identifierCase) {
        this.delegate = delegate;
        this.placeholderStyle = placeholderStyle;
        this.identifierCase = identifierCase;
    }

    /** {@code null} arguments keep the current setting. Wrapping a wrapper unwraps it first. */
    static Dialect of(Dialect dialect, PlaceholderStyle style, IdentifierCase identifierCase) {
        if (dialect instanceof CustomizedDialect c) {
            return new CustomizedDialect(c.delegate,
                    style != null ? style : c.placeholderStyle,
                    identifierCase != null ? identifierCase : c.identifierCase);
        }
        return new CustomizedDialect(dialect, style, identifierCase);
    }

    @Override
    public String name() {
        return delegate.name();
    }

    // placeholder(int) is deliberately not overridden: the interface default picks "?" or
    // nativePlaceholder() from this wrapper's placeholderStyle().

    @Override
    public String nativePlaceholder(int position) {
        return delegate.nativePlaceholder(position);
    }

    @Override
    public PlaceholderStyle placeholderStyle() {
        return placeholderStyle != null ? placeholderStyle : delegate.placeholderStyle();
    }

    @Override
    public String openQuote() {
        return delegate.openQuote();
    }

    @Override
    public String closeQuote() {
        return delegate.closeQuote();
    }

    @Override
    public String quoteIdentifier(String identifier) {
        return delegate.quoteIdentifier(identifier);
    }

    @Override
    public IdentifierCase identifierCase() {
        return identifierCase != null ? identifierCase : delegate.identifierCase();
    }

    @Override
    public String paginationClause(long page, long size) {
        return delegate.paginationClause(page, size);
    }

    @Override
    public boolean mergesPaginationWithOrderBy() {
        return delegate.mergesPaginationWithOrderBy();
    }

    @Override
    public String orderByWithPagination(String orderClause, long page, long size) {
        return delegate.orderByWithPagination(orderClause, page, size);
    }

    @Override
    public String lowerFunction(String column) {
        return delegate.lowerFunction(column);
    }

    @Override
    public Object lowerValue(Object value) {
        return delegate.lowerValue(value);
    }

    @Override
    public String likeWildcards() {
        return delegate.likeWildcards();
    }

    @Override
    public String jsonExtract(String column, List<Object> path, JsonType type) {
        return delegate.jsonExtract(column, path, type);
    }

    @Override
    public ReturningStyle returningStyle() {
        return delegate.returningStyle();
    }

    @Override
    public boolean supportsMultiRowValues() {
        return delegate.supportsMultiRowValues();
    }

    @Override
    public String toString() {
        return delegate.name() + "[placeholders=" + placeholderStyle() + ", identifierCase=" + identifierCase() + "]";
    }
}
