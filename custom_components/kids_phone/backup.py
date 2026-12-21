"""Put a recovery marker into Home Assistant configuration backups."""
import os
from pathlib import Path
import stat

# Separate from kids_phone_restore, which the operator controls.
MARKER = "kids_phone_backup_hold"
_PENDING = "kids_phone_backup_marker"


def _identity(info):
    return info.st_dev, info.st_ino, info.st_ctime_ns, info.st_size


def _inspect(path):
    try:
        info = path.lstat()
    except FileNotFoundError:
        return None
    if not stat.S_ISREG(info.st_mode) or info.st_size or info.st_nlink != 1:
        raise RuntimeError("Expected an empty regular file for the Kids Phone backup marker")
    return _identity(info)


def _prepare(path, configured):
    if not configured and not (path.parent / ".storage" / "kids_phone.household").exists():
        return None
    try:
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    except FileExistsError:
        # Leave any marker from a previous interrupted backup in place.
        if _inspect(path) is None:
            raise RuntimeError("Kids Phone backup marker disappeared") from None
        return None
    try:
        return _identity(os.fstat(fd))
    finally:
        os.close(fd)


def _finish(path, identity):
    if _inspect(path) != identity:
        raise RuntimeError("Kids Phone backup marker changed")
    path.unlink()


async def startup_marker(hass):
    return await hass.async_add_executor_job(_inspect, Path(hass.config.path(MARKER)))


async def consume(hass, identity):
    await hass.async_add_executor_job(_finish, Path(hass.config.path(MARKER)), identity)


async def async_pre_backup(hass):
    """Mark a live or persisted household before Core copies files."""
    household = hass.data.get("kids_phone")
    configured = household is not None and household.state is not None
    path = Path(hass.config.path(MARKER))
    identity = await hass.async_add_executor_job(_prepare, path, configured)
    if identity is not None:
        hass.data[_PENDING] = identity


async def async_post_backup(hass):
    """Clean up only this backup's unchanged marker on the source."""
    identity = hass.data.pop(_PENDING, None)
    if identity is not None:
        await consume(hass, identity)
