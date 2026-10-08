package ar.edu.utn.frc.tup.p4.usersservice.users.services;

public class UserAgentNormalizer {

    public static String getBrowserFamily(String userAgent) {
        if (userAgent == null) return "Unknown";
        String lower = userAgent.toLowerCase();
        if (lower.contains("edg/") || lower.contains("edge")) return "Edge";
        if (lower.contains("opr/") || lower.contains("opera")) return "Opera";
        if (lower.contains("chrome/")) return "Chrome";
        if (lower.contains("firefox/")) return "Firefox";
        if (lower.contains("safari/") && !lower.contains("chrome/")) return "Safari";
        return "Other";
    }

    public static String getOsFamily(String userAgent) {
        if (userAgent == null) return "Unknown";
        String lower = userAgent.toLowerCase();
        if (lower.contains("windows")) return "Windows";
        if (lower.contains("mac os x") || lower.contains("macintosh")) return "Mac OS X";
        if (lower.contains("android")) return "Android";
        if (lower.contains("linux")) return "Linux";
        if (lower.contains("iphone") || lower.contains("ipad")) return "iOS";
        return "Other";
    }
}
