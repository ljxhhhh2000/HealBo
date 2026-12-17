package com.healbo.bootstrap;

import com.healbo.hospital.Department;
import com.healbo.hospital.DepartmentRepository;
import com.healbo.hospital.Doctor;
import com.healbo.hospital.DoctorRepository;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("!test")
public class DevDataSeeder {
    private static final List<String> DEPARTMENT_NAMES =
        List.of("内科", "外科", "儿科", "风湿免疫科");

    @Bean
    CommandLineRunner seedData(
        DepartmentRepository departments,
        DoctorRepository doctors,
        @Value("${healbo.demo.seed-accounts:true}") boolean seedAccounts
    ) {
        return args -> {
            if (!seedAccounts) {
                return;
            }
            seedDepartmentsAndDoctors(departments, doctors);
        };
    }

    private void seedDepartmentsAndDoctors(
        DepartmentRepository departments,
        DoctorRepository doctors
    ) {
        for (String name : DEPARTMENT_NAMES) {
            Department department = departments.findAll().stream()
                .filter(existing -> existing.getName().equals(name))
                .findFirst()
                .orElseGet(() -> departments.save(new Department(name, name + "门诊")));

            if (doctors.findByDepartmentIdAndActiveTrue(department.getId()).isEmpty()) {
                doctors.save(new Doctor(
                    department.getId(),
                    uniqueDoctorName(name, doctors.findAll()),
                    "主治医师",
                    name
                ));
            }
        }
    }

    private String uniqueDoctorName(String departmentName, List<Doctor> existingDoctors) {
        String baseName = departmentName + "测试医生";
        if (existingDoctors.stream().noneMatch(doctor -> doctor.getName().equals(baseName))) {
            return baseName;
        }
        String activeName = baseName + "（启用）";
        if (existingDoctors.stream().noneMatch(doctor -> doctor.getName().equals(activeName))) {
            return activeName;
        }
        int suffix = 2;
        while (true) {
            String candidate = activeName + suffix;
            if (existingDoctors.stream().noneMatch(doctor -> doctor.getName().equals(candidate))) {
                return candidate;
            }
            suffix++;
        }
    }
}
