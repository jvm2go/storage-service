package com.teletronics.storage.file;

import com.teletronics.storage.common.ValidationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

public record FileListQuery(String tag, FileSortField sortField, Sort.Direction direction, int page, int size) {

    public static final int MAX_PAGE_SIZE = 100;

    public FileListQuery {
        if (page < 0) {
            throw new ValidationException("page must be >= 0");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ValidationException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
    }

    public Pageable toPageable() {
        // secondary sort by id keeps pages stable when the primary values are equal
        Sort sort = Sort.by(direction, sortField.property()).and(Sort.by(Sort.Direction.ASC, "_id"));
        return PageRequest.of(page, size, sort);
    }
}
