package com.teletronics.storage.file;

import com.teletronics.storage.common.ValidationException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileSortFieldTest {

    @ParameterizedTest
    @CsvSource({
            "filename, FILENAME",
            "uploadDate, UPLOAD_DATE",
            "upload_date, UPLOAD_DATE",
            "TAG, TAG",
            "contentType, CONTENT_TYPE",
            "size, SIZE"
    })
    void parsesApiNames(String value, FileSortField expected) {
        assertThat(FileSortField.parse(value)).isEqualTo(expected);
    }

    @Test
    void tagSortsByTagsArray() {
        assertThat(FileSortField.TAG.property()).isEqualTo("tags");
    }

    @Test
    void rejectsUnknownField() {
        assertThatThrownBy(() -> FileSortField.parse("ownerId")).isInstanceOf(ValidationException.class);
    }
}
