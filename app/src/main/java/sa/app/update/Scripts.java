package sa.app.update;

/** Shell and PowerShell scripts that install a release once TAS II has closed, then start it again. */
final class Scripts {

    /** POSIX script taking the install kind, process id, release folder, version and app path as arguments. */
    static final String POSIX = """
        kind=$1; pid=$2; base=$3; version=$4; app=$5
        while kill -0 "$pid" 2>/dev/null; do sleep 1; done
        echo "$(date) installing TAS II $version ($kind)"
        get() { if command -v curl >/dev/null 2>&1; then curl -fsSL "$1" -o "$2"; else wget -qO "$2" "$1"; fi; }
        sum() { if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1"; else shasum -a 256 "$1"; fi \
            | cut -d' ' -f1; }
        check() { want=$(awk -v a="$1" '$2 == a {print $1}' "$dir/SHA256SUMS"); [ -n "$want" ] \
            && [ "$want" = "$(sum "$dir/$1")" ]; }
        dir=$(mktemp -d)
        ok=1
        if get "$base/SHA256SUMS" "$dir/SHA256SUMS"; then
            case "$kind" in
                APPIMAGE)
                    case "$(uname -m)" in aarch64|arm64) cpu=aarch64 ;; *) cpu=x86_64 ;; esac
                    name="TAS_II-$version-$cpu.AppImage"
                    get "$base/$name" "$dir/$name" && check "$name" && chmod 755 "$dir/$name" \
                        && cp "$dir/$name" "$app.new" && mv -f "$app.new" "$app" && ok=0 ;;
                LINUX_SYSTEM)
                    if command -v pkexec >/dev/null 2>&1; then
                        get "$base/install.sh" "$dir/install.sh" && check install.sh \
                            && pkexec env TAS_II_BASE_URL="$base" sh "$dir/install.sh" install && ok=0
                    else
                        echo "pkexec is missing; run: curl -fsSL $base/install.sh | sh"
                    fi ;;
                MAC)
                    get "$base/install.sh" "$dir/install.sh" && check install.sh \
                        && TAS_II_BASE_URL="$base" sh "$dir/install.sh" install && ok=0 ;;
            esac
        fi
        rm -rf "$dir"
        echo "$(date) update finished with status $ok"
        if [ "$kind" = MAC ]; then open -a "TAS II"; else nohup "$app" >/dev/null 2>&1 & fi
        """;

    private Scripts() {
    }

    /** PowerShell that waits for the process, runs the release's checked install.ps1, then starts TAS II. */
    static String windows(long pid, String base, String exe) {
        return "$p = " + pid + "; $base = " + quote(base) + "; $exe = " + quote(exe) + "\n"
            + """
            Wait-Process -Id $p -ErrorAction SilentlyContinue
            Start-Sleep -Seconds 1
            "$(Get-Date) installing from $base"
            $ProgressPreference = 'SilentlyContinue'
            $dir = Join-Path $env:TEMP ('tas-ii-update-' + [guid]::NewGuid())
            New-Item -ItemType Directory -Path $dir | Out-Null
            try {
                $sums = (Invoke-WebRequest -UseBasicParsing "$base/SHA256SUMS").Content
                if ($sums -is [byte[]]) { $sums = [Text.Encoding]::UTF8.GetString($sums) }
                $line = ($sums -split "`r?`n") | Where-Object { $_ -match '\\sinstall\\.ps1$' } | Select-Object -First 1
                $script = Join-Path $dir 'install.ps1'
                Invoke-WebRequest -UseBasicParsing "$base/install.ps1" -OutFile $script
                if (-not $line -or (Get-FileHash $script -Algorithm SHA256).Hash -ne ($line -split '\\s+')[0]) {
                    throw 'install.ps1 does not match SHA256SUMS'
                }
                $env:TAS_II_BASE_URL = $base
                & ([scriptblock]::Create((Get-Content -Raw $script))) install
            } catch {
                "update failed: $_"
            } finally {
                Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $dir
            }
            Start-Process -FilePath $exe
            """;
    }

    // PowerShell single-quoted string literal.
    private static String quote(String s) {
        return "'" + s.replace("'", "''") + "'";
    }
}
