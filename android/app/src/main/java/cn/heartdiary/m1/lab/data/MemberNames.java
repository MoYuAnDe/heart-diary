package cn.heartdiary.m1.lab.data;

/** Display names are profile data; role IDs remain stable authorization identifiers. */
public final class MemberNames {
    private MemberNames() {}

    public static String displayName(String role, String profileName, String unknownName) {
        if ("admin".equals(role)) return "管理员";
        if (!"peng".equals(role) && !"ping".equals(role)) return unknownName;
        String name = profileName == null ? "" : profileName.trim();
        if (!name.isEmpty() && !name.equals("null")) return name;
        return "peng".equals(role) ? "成员一" : "成员二";
    }
}
