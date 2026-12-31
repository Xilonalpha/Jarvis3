import com.xilon.jarvis.DownloadResumePolicy;

public final class DownloadResumePolicySelfTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Resume policy check failed");
    }

    public static void main(String[] args) {
        String tag = "\"version-a\"";
        check(DownloadResumePolicy.strongEtag(tag));
        check(!DownloadResumePolicy.strongEtag("W/" + tag));
        check(!DownloadResumePolicy.strongEtag("\"a\nb\""));
        check(!DownloadResumePolicy.strongEtag(null));
        check(DownloadResumePolicy.acceptsRange(25, 100, tag, tag, "bytes 25-99/100", 75, null));
        check(DownloadResumePolicy.acceptsRange(25, 100, tag, tag, "bytes 25-99/100", -1, "identity"));
        check(!DownloadResumePolicy.acceptsRange(25, 100, tag, "\"version-b\"", "bytes 25-99/100", 75, null));
        check(!DownloadResumePolicy.acceptsRange(25, 100, tag, tag, "bytes 0-99/100", 100, null));
        check(!DownloadResumePolicy.acceptsRange(25, 100, tag, tag, "bytes 25-90/100", 66, null));
        check(!DownloadResumePolicy.acceptsRange(25, 100, tag, tag, "bytes 25-99/101", 75, null));
        check(!DownloadResumePolicy.acceptsRange(25, 100, tag, tag, "bytes 25-99/100", 74, null));
        check(!DownloadResumePolicy.acceptsRange(25, 100, tag, tag, "bytes 25-99/100", 75, "gzip"));
        check(!DownloadResumePolicy.acceptsRange(25, 100, tag, tag, "bytes 9999999999999999999999-99/100", 75, null));
        check(!DownloadResumePolicy.acceptsRange(25, 100, tag, tag, "bytes 25-99/*", 75, null));
        check(!DownloadResumePolicy.acceptsRange(100, 100, tag, tag, "bytes 100-99/100", 0, null));
        check(DownloadResumePolicy.key("abc").equals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"));
        System.out.println("DownloadResumePolicy: 16 checks passed");
    }
}
