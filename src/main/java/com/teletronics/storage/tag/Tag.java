package com.teletronics.storage.tag;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Tag dictionary. The id is the normalized (lower-cased) tag name. */
@Document("tags")
public class Tag {

    @Id
    private String name;

    public Tag() {
    }

    public Tag(String name) {
        this.name = name;
    }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
}
