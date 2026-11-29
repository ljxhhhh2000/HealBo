package com.healbo.bootstrap;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.healbo.hospital.DepartmentRepository;
import com.healbo.hospital.DoctorRepository;
import com.healbo.identity.PatientProfileRepository;
import com.healbo.identity.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class DisabledDemoSeederTest {
    @Test
    void disabledDemoSeedingCreatesNoAccountsOrHospitalFixtures() {
        UserRepository users = mock(UserRepository.class);
        PatientProfileRepository profiles = mock(PatientProfileRepository.class);
        DepartmentRepository departments = mock(DepartmentRepository.class);
        DoctorRepository doctors = mock(DoctorRepository.class);

        new ApplicationContextRunner()
            .withUserConfiguration(DevDataSeeder.class)
            .withBean(UserRepository.class, () -> users)
            .withBean(PatientProfileRepository.class, () -> profiles)
            .withBean(DepartmentRepository.class, () -> departments)
            .withBean(DoctorRepository.class, () -> doctors)
            .withPropertyValues("healbo.demo.seed-accounts=false")
            .run(context -> {
                try {
                    context.getBean("seedData", org.springframework.boot.CommandLineRunner.class).run();
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
                verifyNoInteractions(users, profiles, departments, doctors);
            });
    }
}
