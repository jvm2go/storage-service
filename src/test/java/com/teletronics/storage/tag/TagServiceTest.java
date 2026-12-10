package com.teletronics.storage.tag;

import com.teletronics.storage.common.ValidationException;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class TagServiceTest {

    private final TagService tagService = new TagService(mock(MongoTemplate.class));

    @Test
    void tagsAreCaseInsensitive() {
        assertThat(tagService.normalizeAll(List.of("TAG", "tAg", " tag "))).containsExactly("tag");
    }

    @Test
    void blankTagsAreIgnored() {
        assertThat(tagService.normalizeAll(List.of("a", "", "  "))).containsExactly("a");
    }

    @Test
    void noTagsGiveEmptyList() {
        assertThat(tagService.normalizeAll(null)).isEmpty();
    }

    @Test
    void atMostFiveTags() {
        assertThat(tagService.normalizeAll(List.of("a", "b", "c", "d", "e"))).hasSize(5);
        assertThatThrownBy(() -> tagService.normalizeAll(List.of("a", "b", "c", "d", "e", "f")))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void duplicatesDoNotCountTowardsLimit() {
        assertThat(tagService.normalizeAll(List.of("a", "A", "b", "c", "d", "e"))).hasSize(5);
    }
}
