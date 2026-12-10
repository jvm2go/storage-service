package com.teletronics.storage.tag;

import com.teletronics.storage.common.ValidationException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class TagService {

    public static final int MAX_TAGS_PER_FILE = 5;
    private static final int MAX_TAG_LENGTH = 50;

    private final MongoTemplate mongoTemplate;

    public TagService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /** "TAG" and "tAg" are the same tag. */
    public static String normalize(String tag) {
        return tag == null ? null : tag.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Normalizes, de-duplicates and validates the tags of a file.
     */
    public List<String> normalizeAll(Collection<String> rawTags) {
        if (rawTags == null || rawTags.isEmpty()) {
            return List.of();
        }
        Set<String> result = new LinkedHashSet<>();
        for (String raw : rawTags) {
            String tag = normalize(raw);
            if (tag == null || tag.isEmpty()) {
                continue;
            }
            if (tag.length() > MAX_TAG_LENGTH) {
                throw new ValidationException("Tag is too long: " + tag);
            }
            result.add(tag);
        }
        if (result.size() > MAX_TAGS_PER_FILE) {
            throw new ValidationException("A file can have at most " + MAX_TAGS_PER_FILE + " tags");
        }
        return List.copyOf(result);
    }

    /** Creates tags that do not exist yet. Upsert keeps it safe for parallel requests. */
    public void ensureExist(Collection<String> normalizedTags) {
        for (String tag : normalizedTags) {
            mongoTemplate.upsert(
                    Query.query(Criteria.where("_id").is(tag)),
                    new Update().setOnInsert("_id", tag),
                    Tag.class);
        }
    }
}
