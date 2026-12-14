package com.endev.tutoring.service;

import com.endev.tutoring.entity.AccountEntity;
import com.endev.tutoring.exception.DuplicateEmailException;
import com.endev.tutoring.exception.DuplicateUsernameException;
import com.endev.tutoring.exception.InvalidSignUpException;
import com.endev.tutoring.messaging.AccountRegistered;
import com.endev.tutoring.messaging.KafkaProducer;
import com.endev.tutoring.messaging.Topics;
import com.endev.tutoring.model.Account;
import com.endev.tutoring.model.SignUp;
import com.endev.tutoring.repository.AccountRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

// Sign-up and account lookup for the app_user table.
//
// The profile (name, subject, price) lives in catalog-service, in another database. So sign-up:
//   1. saves the account here, with a new profile id
//   2. sends an "accounts.registered" event to Kafka with that id and the profile fields
// catalog-service reads the event and makes the tutor or student row with the same id a moment later.
@Service
public class AccountService {

    private final AccountRepository accounts;
    private final KafkaProducer kafkaProducer;
    private final PasswordEncoder passwordEncoder;

    public AccountService(AccountRepository accounts, KafkaProducer kafkaProducer, PasswordEncoder passwordEncoder) {
        this.accounts = accounts;
        this.kafkaProducer = kafkaProducer;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public Account register(SignUp form) {
        // people sign up with an email; it doubles as the username unless one was given
        String email = form.email() == null ? null : form.email().trim().toLowerCase(Locale.ROOT);
        String username = form.username() == null || form.username().isBlank() ? email : form.username();
        SignUp signUp = new SignUp(username, form.password(), form.role(), form.name(), email,
                form.subject(), form.hourlyRate(), form.bio());
        if (accounts.findByUsername(signUp.username()).isPresent()) {
            throw new DuplicateUsernameException(signUp.username());
        }
        if (accounts.emailTaken(signUp.email())) {
            throw new DuplicateEmailException(signUp.email());
        }
        // a tutor needs a subject and a price, a student only a name and an email
        boolean tutor = Account.TUTOR.equals(signUp.role());
        if (tutor && (signUp.subject() == null || signUp.subject().isBlank())) {
            throw new InvalidSignUpException("subject is required for a tutor");
        }
        if (tutor && signUp.hourlyRate() == null) {
            throw new InvalidSignUpException("hourlyRate is required for a tutor");
        }

        // 1. the login row, with the password BCrypt-hashed: {bcrypt}$2a$10$...
        UUID profileId = UUID.randomUUID();
        AccountEntity row = new AccountEntity();
        row.setId(UUID.randomUUID());
        row.setUsername(signUp.username());
        row.setEmail(signUp.email());
        row.setPasswordHash(passwordEncoder.encode(signUp.password()));
        row.setRole(signUp.role());
        row.setTutorId(tutor ? profileId : null);
        row.setStudentId(tutor ? null : profileId);
        try {
            accounts.insert(row);
            // flush inside the try, so two sign-ups racing for one name or email end here, not at commit
            accounts.flush();
        } catch (DataIntegrityViolationException e) {
            if (UniqueViolation.is(e)) {
                throw new DuplicateUsernameException(signUp.username());
            }
            throw e;
        }

        // 2. tell catalog-service, through Kafka, to make the profile
        kafkaProducer.sendEvent(Topics.ACCOUNTS_REGISTERED, profileId, tutor
                ? new AccountRegistered(profileId, signUp.role(), signUp.name(), signUp.email(),
                        signUp.subject(), signUp.hourlyRate(), signUp.bio() == null ? "" : signUp.bio())
                : new AccountRegistered(profileId, signUp.role(), signUp.name(), signUp.email(),
                        null, null, null));
        return toAccount(row);
    }

    @Transactional(readOnly = true)
    public Optional<Account> find(String username) {
        return accounts.findByUsername(username).map(AccountService::toAccount);
    }

    private static Account toAccount(AccountEntity row) {
        return new Account(row.getId(), row.getUsername(), row.getRole(), row.getStudentId(), row.getTutorId());
    }
}
