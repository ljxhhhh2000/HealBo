package com.healbo.bootstrap;

import com.healbo.booking.AuditService;
import com.healbo.identity.AccountRules;
import com.healbo.identity.UserDocument;
import com.healbo.identity.UserRepository;
import java.util.Set;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public class AccountBootstrap implements ApplicationRunner {
    private final MongoTemplate mongo;
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final AuditService audit;
    private final String email;
    private final String password;

    public AccountBootstrap(MongoTemplate mongo, UserRepository users, PasswordEncoder encoder, AuditService audit,
            @Value("${HEALBO_BOOTSTRAP_ADMIN_EMAIL:}") String email,
            @Value("${HEALBO_BOOTSTRAP_ADMIN_PASSWORD:}") String password) {
        this.mongo = mongo;
        this.users = users;
        this.encoder = encoder;
        this.audit = audit;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        var collection = mongo.getCollection("users");
        var legacy = new Document("version", new Document("$exists", false));
        for (Document doc : collection.find(legacy)) {
            String username = doc.getString("username");
            Document update = new Document("version", 0L);
            if (AccountRules.phone(username)) update.append("phone", username);
            else if (!AccountRules.email(username)) {
                String address = username + "@legacy.invalid";
                if (!AccountRules.email(address) || users.existsByUsername(address)) {
                    String prefix = doc.get("_id").toString();
                    address = prefix + "@legacy.invalid";
                    for (int suffix = 1; users.existsByUsername(address); suffix++) {
                        address = prefix + "-" + suffix + "@legacy.invalid";
                    }
                }
                update.append("username", address);
            }
            collection.updateOne(new Document("_id", doc.get("_id")).append("version", legacy.get("version")),
                new Document("$set", update));
        }
        if ((email.isBlank() && password.isBlank()) || users.existsByRolesContaining("ADMIN")) return;
        if (!AccountRules.email(email)) throw AccountRules.invalid("请配置首个管理员邮箱");
        AccountRules.checkPassword(password);
        try {
            UserDocument admin = users.save(new UserDocument(email, encoder.encode(password), Set.of("ADMIN")));
            audit.success("deployer", "ACCOUNT_CREATE", "ACCOUNT", admin.getId(), null);
        } catch (RuntimeException exception) {
            audit.failure("deployer", "ACCOUNT_CREATE", "ACCOUNT", email, null);
            throw exception;
        }
    }
}
