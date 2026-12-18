# MJWatch Android App Links

Deployed from this directory to https://mjsasha.github.io/ through the public
MJSasha/mjsasha.github.io repository. `/.well-known/assetlinks.json` binds the
existing release signing certificate to mobile/TV packages. Manifests restrict
handling to `/mj-watch/join/` and `/mj-watch/title/`.

Installed apps open an HTTPS invitation directly. Room invitations reuse the
same route with a server ID and room code in the fragment. They require an
existing account on that server. The fallback page offers an
explicit Open action and the stable Android APK; after installation the same
page can open the retained invitation. Registration and password entry happen
only in MJWatch. There are no registration forms, analytics, remote scripts,
auto-redirects or requests containing invitation data. Fields stay in the URL
fragment; the page uses no-referrer and connect-src none.

Shared title links use `/mj-watch/title/` and carry a title, an optional catalog
ID and an optional year. The browser page offers an explicit open action, APK
downloads and a TMDB page for catalog titles. Deploy the new directory to the
public site alongside the Android release that handles the route.

Keep the association in sync with scripts/test-signing-cert.sha256 only during
an explicitly planned signing-key migration.
