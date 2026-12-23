# Reads a bill photo or PDF with the text reader built into Windows 10/11 (Windows.Media.Ocr).
# Free, offline, nothing to install. Prints one line per page and per word, tab-separated:
#   P <page> <turn> <width> <height>        (turn = degrees the photo was turned clockwise to read it)
#   W <line> <x> <y> <w> <h> <text>          (pixels of the upright page)
# Sideways and upside-down photos are tried in every direction; the direction that reads best is kept.
param([Parameter(Mandatory = $true)][string]$Path)
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

Add-Type -AssemblyName System.Runtime.WindowsRuntime
Add-Type -AssemblyName System.Drawing
$null = [Windows.Storage.StorageFile, Windows.Storage, ContentType = WindowsRuntime]
$null = [Windows.Storage.Streams.InMemoryRandomAccessStream, Windows.Storage.Streams, ContentType = WindowsRuntime]
$null = [Windows.Media.Ocr.OcrEngine, Windows.Foundation, ContentType = WindowsRuntime]
$null = [Windows.Graphics.Imaging.BitmapDecoder, Windows.Graphics, ContentType = WindowsRuntime]
$null = [Windows.Globalization.Language, Windows.Globalization, ContentType = WindowsRuntime]
$null = [Windows.Data.Pdf.PdfDocument, Windows.Data.Pdf, ContentType = WindowsRuntime]

$asTaskOp = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]
$asTaskAction = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncAction' })[0]
function Await($op, [Type]$t) { $task = $asTaskOp.MakeGenericMethod($t).Invoke($null, @($op)); $task.Wait(-1) | Out-Null; $task.Result }
function AwaitAction($op) { $task = $asTaskAction.Invoke($null, @($op)); $task.Wait(-1) | Out-Null }

$engine = $null
try { $engine = [Windows.Media.Ocr.OcrEngine]::TryCreateFromLanguage([Windows.Globalization.Language]::new('en-US')) } catch { }
if ($engine -eq $null) { $engine = [Windows.Media.Ocr.OcrEngine]::TryCreateFromUserProfileLanguages() }
if ($engine -eq $null) { [Console]::Error.WriteLine('NO_OCR_LANGUAGE'); exit 3 }
$maxDim = [Windows.Media.Ocr.OcrEngine]::MaxImageDimension

function Recognize($stream) {
    $decoder = Await ([Windows.Graphics.Imaging.BitmapDecoder]::CreateAsync($stream)) ([Windows.Graphics.Imaging.BitmapDecoder])
    $bmp = Await ($decoder.GetSoftwareBitmapAsync()) ([Windows.Graphics.Imaging.SoftwareBitmap])
    Await ($engine.RecognizeAsync($bmp)) ([Windows.Media.Ocr.OcrResult])
}

# How well a reading went: words that look like real words or numbers (upside-down text reads as gibberish).
function Score($res) {
    $good = 0
    foreach ($l in $res.Lines) { foreach ($w in $l.Words) {
        if ($w.Text -cmatch '^[A-Z][A-Za-z]{2,}[.:,]?$' -or $w.Text -match '^\d[\d.,/:-]*$') { $good++ }
    } }
    $good
}

function Emit($page, $turn, $width, $height, $res, $scale) {
    [Console]::Out.WriteLine("P`t$page`t$turn`t$([int]($width / $scale))`t$([int]($height / $scale))")
    $n = 0
    foreach ($l in $res.Lines) {
        $n++
        foreach ($w in $l.Words) {
            $r = $w.BoundingRect
            $t = $w.Text -replace "[`t`r`n]", ' '
            [Console]::Out.WriteLine("W`t$n`t$([int]($r.X / $scale))`t$([int]($r.Y / $scale))`t$([int]($r.Width / $scale))`t$([int]($r.Height / $scale))`t$t")
        }
    }
}

function ImageStream([System.Drawing.Image]$img) {
    $ms = New-Object System.IO.MemoryStream
    $img.Save($ms, [System.Drawing.Imaging.ImageFormat]::Png)
    $ms.Position = 0
    [System.IO.WindowsRuntimeStreamExtensions]::AsRandomAccessStream($ms)
}

if ($Path.ToLower().EndsWith('.pdf')) {
    $file = Await ([Windows.Storage.StorageFile]::GetFileFromPathAsync($Path)) ([Windows.Storage.StorageFile])
    $doc = Await ([Windows.Data.Pdf.PdfDocument]::LoadFromFileAsync($file)) ([Windows.Data.Pdf.PdfDocument])
    $pages = [Math]::Min([int]$doc.PageCount, 10)
    for ($i = 0; $i -lt $pages; $i++) {
        $p = $doc.GetPage($i)
        $opts = New-Object Windows.Data.Pdf.PdfPageRenderOptions
        $scale = [Math]::Min(2600 / [Math]::Max($p.Size.Width, 1), [Math]::Min(4.0, $maxDim / [Math]::Max($p.Size.Height, 1)))
        $opts.DestinationWidth = [uint32]($p.Size.Width * $scale)
        $opts.DestinationHeight = [uint32]($p.Size.Height * $scale)
        $s = New-Object Windows.Storage.Streams.InMemoryRandomAccessStream
        AwaitAction ($p.RenderToStreamAsync($s, $opts))
        $s.Seek(0)
        $res = Recognize $s
        Emit ($i + 1) 0 $opts.DestinationWidth $opts.DestinationHeight $res $scale
    }
    exit 0
}

$orig = [System.Drawing.Image]::FromFile($Path)
try {
    # small or phone-compressed photos read better enlarged (long edge about 2600 px)
    $long = [Math]::Max($orig.Width, $orig.Height)
    $scale = 1.0
    if ($long -lt 2400) { $scale = [Math]::Min(2.5, 2600 / $long) }
    if ($long * $scale -gt $maxDim) { $scale = $maxDim / $long }
    $best = $null; $bestScore = -1; $bestTurn = 0; $bestW = 0; $bestH = 0
    foreach ($turn in 0, 270, 90, 180) {
        $img = New-Object System.Drawing.Bitmap ([int]($orig.Width * $scale)), ([int]($orig.Height * $scale))
        $g = [System.Drawing.Graphics]::FromImage($img)
        $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
        $g.DrawImage($orig, 0, 0, $img.Width, $img.Height)
        $g.Dispose()
        if ($turn -eq 90) { $img.RotateFlip([System.Drawing.RotateFlipType]::Rotate90FlipNone) }
        elseif ($turn -eq 180) { $img.RotateFlip([System.Drawing.RotateFlipType]::Rotate180FlipNone) }
        elseif ($turn -eq 270) { $img.RotateFlip([System.Drawing.RotateFlipType]::Rotate270FlipNone) }
        $res = Recognize (ImageStream $img)
        $sc = Score $res
        $total = 0; foreach ($l in $res.Lines) { $total += @($l.Words).Count }
        if ($sc -gt $bestScore) { $best = $res; $bestScore = $sc; $bestTurn = $turn; $bestW = $img.Width; $bestH = $img.Height }
        $img.Dispose()
        # an upright photo that reads well needs no other direction
        if ($turn -eq 0 -and $sc -ge 25 -and $sc -ge 0.6 * $total) { break }
    }
    Emit 1 $bestTurn $bestW $bestH $best $scale
} finally {
    $orig.Dispose()
}
