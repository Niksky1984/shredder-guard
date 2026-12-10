# Word Shredder: uploads the changed site files to GitHub without the web page (when GitHub's upload page gives "500").
# Put this file (and upload_site.bat) INSIDE the unzipped WordShredder folder, next to index.html, then double-click upload_site.bat.
$owner  = 'Niksky1984'
$repo   = 'wordshredder'
$branch = 'main'
$files  = 'index.html', 'admin.html', 'parent.html', 'editor.html', 'README.md'

[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
Write-Host "Word Shredder upload to github.com/$owner/$repo ($branch)" -ForegroundColor Cyan
$token = Read-Host 'Paste the GitHub token that Studio uses (it is not saved anywhere)'
$h = @{ Authorization = "Bearer $($token.Trim())"; Accept = 'application/vnd.github+json'; 'X-GitHub-Api-Version' = '2022-11-28'; 'User-Agent' = 'wordshredder-upload' }
$ok = 0
foreach ($f in $files) {
    $path = Join-Path $PSScriptRoot $f
    if (-not (Test-Path $path)) { Write-Host "  skip $f (not in this folder)" -ForegroundColor Yellow; continue }
    $url = "https://api.github.com/repos/$owner/$repo/contents/${f}"
    $sha = $null
    try { $sha = (Invoke-RestMethod -Uri "${url}?ref=$branch" -Headers $h).sha } catch { }
    $body = @{ message = "Word Shredder update: $f"; content = [Convert]::ToBase64String([IO.File]::ReadAllBytes($path)); branch = $branch }
    if ($sha) { $body.sha = $sha }
    for ($try = 1; $try -le 3; $try++) {
        try {
            Invoke-RestMethod -Method Put -Uri $url -Headers $h -Body ($body | ConvertTo-Json) -ContentType 'application/json' | Out-Null
            Write-Host "  OK  $f" -ForegroundColor Green; $ok++; break
        } catch {
            $code = $_.Exception.Response.StatusCode.value__
            if ($code -eq 401 -or $code -eq 403 -or $code -eq 404) { Write-Host "  NO  $f : token not accepted ($code). Use the token Studio uses (Contents: Read and write on $repo)." -ForegroundColor Red; break }
            Write-Host "  ... $f failed ($code), trying again" -ForegroundColor Yellow; Start-Sleep -Seconds 5
        }
    }
}
Write-Host ""
Write-Host "$ok of $($files.Count) files uploaded. His app updates within 1-2 minutes." -ForegroundColor Cyan
Read-Host 'Press Enter to close'
