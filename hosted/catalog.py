"""Only public listing metadata enters the shared staging index."""
from html.parser import HTMLParser
import urllib.request
from urllib.parse import urlsplit,parse_qs

from custom_components.kids_phone.policy import valid_app_package,require


class DirectOnly(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,*args):
        return None


class Listing(HTMLParser):
    title = canonical = None

    def handle_starttag(self,tag,attrs):
        fields=dict(attrs)
        if tag=="meta" and fields.get("property")=="og:title":
            self.title=fields.get("content")
        if tag=="link" and fields.get("rel")=="canonical":
            self.canonical=fields.get("href")


def verify(pkg):
    require(valid_app_package(pkg))
    # Construct a new URL. Never forward pasted links, query parameters, cookies or identity.
    url="https://play.google.com/store/apps/details?id="+pkg+"&hl=en&gl=US"
    listing=Listing()
    try:
        with urllib.request.build_opener(DirectOnly()).open(url,timeout=4) as response:
            require(response.status==200 and response.headers.get_content_type()=="text/html")
            listing.feed(response.read(2*1024*1024).decode("utf-8","replace"))
    except OSError:
        raise ValueError("Listing unavailable") from None
    parsed=urlsplit(listing.canonical or "")
    require(parsed.scheme=="https" and parsed.netloc=="play.google.com" and
            parsed.path=="/store/apps/details" and parse_qs(parsed.query).get("id")==[pkg])
    title=(listing.title or "").removesuffix(" - Apps on Google Play").strip()
    require(0<len(title)<=120 and title.isprintable())
    return title
