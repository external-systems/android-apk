# Docs settings that differ from the org defaults (flakeModules.docs). The
# site is also what the demo APK wraps: https://android-apk.external.systems/
_: {
  perSystem.docs = {
    repo = "android-apk";
    settings = {
      site_name = "external-systems android-apk";
      nav = [
        {Home = "index.md";}
        {Camera = "camera.md";}
        {Lockdown = "lockdown.md";}
        {"Build and deploy" = "build.md";}
        {Tailscale = "tailscale.md";}
        {Troubleshooting = "troubleshooting.md";}
      ];
      # The camera and lockdown demos (documentation/docs/javascripts/).
      extra_javascript = ["javascripts/demo.js"];
    };
  };
}
