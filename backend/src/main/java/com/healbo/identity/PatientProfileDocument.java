package com.healbo.identity;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("patient_profiles")
public class PatientProfileDocument {
    @Id
    private String id;
    @Indexed(unique = true)
    private String userId;
    private String displayName;
    private String phoneMasked;
    private String birthDate;

    protected PatientProfileDocument() {}

    public PatientProfileDocument(String userId, String displayName) {
        this.userId = userId;
        this.displayName = displayName;
    }

    public String getUserId() { return userId; }
    public String getDisplayName() { return displayName; }
    public String getPhoneMasked() { return phoneMasked; }
    public String getBirthDate() { return birthDate; }
}
