package com.codechallenge.problem.problem_service.catalog;

import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;

@Service
class CatalogService {
    interface ProgressReader {
        CatalogQuery.Progress read(UUID user);
    }

    interface VersionAccess {
        boolean permits(UUID user, String problem, String version);
    }

    private final Optional<ProgressReader> progress;
    private final Optional<VersionAccess> access;
    private final CatalogRepository repository;
    private final CatalogCursor cursors;
    private final CatalogIdentity identity;

    CatalogService(
            CatalogRepository repository,
            CatalogCursor cursors,
            CatalogIdentity identity,
            Optional<ProgressReader> progress,
            Optional<VersionAccess> access) {
        this.repository = repository;
        this.cursors = cursors;
        this.identity = identity;
        this.progress = progress;
        this.access = access;
    }

    CatalogQuery.Page list(CatalogQuery query, String cursor, HttpHeaders headers) {
        UUID user = identity.current(headers);
        if (query.myStatus() != null && user == null) throw CatalogError.unauthorized();
        var after = cursors.decode(query, user, cursor);
        CatalogQuery.Progress state = null;
        if (query.myStatus() != null) {
            state = progress.orElseThrow(CatalogError::unavailable).read(user);
            if (state == null || !user.equals(state.user()) || state.solved() == null || state.attempted() == null)
                throw CatalogError.unavailable();
        }
        var rows = repository.list(query, after, state);
        String next = rows.size() > query.limit()
                ? cursors.encode(query, user, rows.get(query.limit() - 1).key())
                : null;
        return new CatalogQuery.Page(
                rows.stream()
                        .limit(query.limit())
                        .map(CatalogQuery.Row::summary)
                        .toList(),
                next);
    }

    CatalogQuery.Detail detail(String problem, String version, HttpHeaders headers) {
        UUID user = identity.current(headers);
        return repository.detail(problem, version, false).orElseGet(() -> {
            if (user == null || access.isEmpty() || !access.get().permits(user, problem, version))
                throw CatalogError.missing();
            return repository.detail(problem, version, true).orElseThrow(CatalogError::missing);
        });
    }
}
