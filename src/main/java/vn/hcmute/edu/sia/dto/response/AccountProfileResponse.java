package vn.hcmute.edu.sia.dto.response;

import java.util.UUID;
import vn.hcmute.edu.sia.dto.response.AcademicOptionsResponse.Option;
import vn.hcmute.edu.sia.entity.AdvisorProfile;
import vn.hcmute.edu.sia.entity.StudentProfile;
import vn.hcmute.edu.sia.enums.AccountRole;

public record AccountProfileResponse(
        UUID accountId,
        String fullName,
        String email,
        AccountRole role,
        boolean mustChangePassword,
        Student studentProfile,
        Advisor advisorProfile
) {
    public record Student(Option major, Option educationSystem, Option cohort, String academicContext) {
        public static Student from(StudentProfile profile) {
            return new Student(Option.from(profile.getMajor()), Option.from(profile.getEducationSystem()),
                    Option.from(profile.getCohort()), profile.getAcademicContext());
        }
    }

    public record Advisor(String departmentName, String phoneNumber, String note) {
        public static Advisor from(AdvisorProfile profile) {
            return new Advisor(profile.getDepartment().getName(), profile.getPhoneNumber(), profile.getNote());
        }
    }
}
