#!/usr/bin/env python3
"""Turn wifi.ini into NetworkManager profiles that connect by themselves. Run by install.sh as root."""
import configparser
import os
import subprocess
import sys
import uuid
from pathlib import Path


def profile(ssid: str, password: str, priority: int, name="wifi") -> str:
    if not 1 <= len(ssid.encode()) <= 32:
        raise ValueError("Wi-Fi name must be 1 to 32 characters")
    if not 8 <= len(password) <= 63:
        raise ValueError("Wi-Fi password must be 8 to 63 characters")
    secret = password.replace("\\", "\\\\").replace(" ", "\\s")
    return "\n".join(("[connection]", f"id=edge-{name}",
                      f"uuid={uuid.uuid5(uuid.NAMESPACE_DNS, 'edge-logger/' + ssid)}", "type=wifi",
                      "autoconnect=true", f"autoconnect-priority={priority}", "autoconnect-retries=0", "",
                      "[wifi]", "mode=infrastructure", "powersave=2", "ssid=" + "".join(f"{b};" for b in ssid.encode()), "",
                      "[wifi-security]", "key-mgmt=wpa-psk", f"psk={secret}", "",
                      "[ipv4]", "method=auto", "", "[ipv6]", "method=auto", ""))


def main(source: str, folder="/etc/NetworkManager/system-connections"):
    parser = configparser.ConfigParser(interpolation=None)
    parser.read(source, encoding="utf-8-sig")  # Windows Notepad may add a BOM.
    for name in parser.sections():
        if name == "country":
            subprocess.run(["raspi-config", "nonint", "do_wifi_country", parser[name]["code"]], check=False)
            continue
        for tag, ssid in spellings(name, parser[name]["ssid"]):
            save(Path(folder), tag, ssid, parser[name]["password"], parser[name].getint("priority", 10))
        print("Wi-Fi saved:", parser[name]["ssid"])
    subprocess.run(["nmcli", "connection", "reload"], check=False)


def spellings(name: str, ssid: str) -> list[tuple[str, str]]:
    """iPhones name their hotspot with a curly apostrophe. Save both spellings when there is one."""
    plain = ssid.replace("\u2019", "'")
    return [(name, ssid)] if "'" not in plain else [(name, plain), (name + "-curly", plain.replace("'", "\u2019"))]


def save(folder: Path, tag: str, ssid: str, password: str, priority: int):
    text = profile(ssid, password, priority, tag)
    target = folder / f"edge-{tag}.nmconnection"
    # NetworkManager ignores profiles that others can read.
    with os.fdopen(os.open(target, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as stream:
        os.fchmod(stream.fileno(), 0o600)
        stream.write(text)


if __name__ == "__main__":
    try:
        main(sys.argv[1])
    except (configparser.Error, KeyError, ValueError, OSError) as exc:
        # Name the problem only: a parser message can repeat the line that holds the password.
        sys.exit(f"wifi.ini not used ({exc if type(exc) in (ValueError, KeyError) else type(exc).__name__}). Check it against wifi.example.ini.")
