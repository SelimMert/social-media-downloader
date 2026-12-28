$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.Drawing

$dir = Split-Path -Parent $MyInvocation.MyCommand.Path
$icoPath = Join-Path $dir "app.ico"

function New-RoundedRectPath([float]$x, [float]$y, [float]$w, [float]$h, [float]$r) {
    $path = New-Object System.Drawing.Drawing2D.GraphicsPath
    $d = $r * 2
    $path.AddArc($x, $y, $d, $d, 180, 90)
    $path.AddArc($x + $w - $d, $y, $d, $d, 270, 90)
    $path.AddArc($x + $w - $d, $y + $h - $d, $d, $d, 0, 90)
    $path.AddArc($x, $y + $h - $d, $d, $d, 90, 90)
    $path.CloseFigure()
    return $path
}

function New-IconPng([int]$size) {
    $bmp = New-Object System.Drawing.Bitmap($size, $size, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.Clear([System.Drawing.Color]::Transparent)

    $pad = [float]($size * 0.06)
    $rectW = [float]($size - $pad * 2)
    $rectH = [float]($size - $pad * 2)
    $radius = [float]($size * 0.24)
    $path = New-RoundedRectPath $pad $pad $rectW $rectH $radius

    $c1 = [System.Drawing.Color]::FromArgb(255, 124, 58, 237) # Violet
    $c2 = [System.Drawing.Color]::FromArgb(255, 236, 72, 153) # Pink
    $grad = New-Object System.Drawing.Drawing2D.LinearGradientBrush(
        (New-Object System.Drawing.PointF(0, 0)),
        (New-Object System.Drawing.PointF($size, $size)),
        $c1, $c2
    )
    $g.FillPath($grad, $path)

    $penWidth = [float][Math]::Max(1.8, $size * 0.095)
    $pen = New-Object System.Drawing.Pen([System.Drawing.Color]::White, $penWidth)
    $pen.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
    $pen.EndCap = [System.Drawing.Drawing2D.LineCap]::Round
    $pen.LineJoin = [System.Drawing.Drawing2D.LineJoin]::Round

    # Download arrow
    $cx = [float]($size * 0.50)
    $g.DrawLine($pen, $cx, [float]($size * 0.25), $cx, [float]($size * 0.60))
    $arrow = New-Object System.Drawing.PointF[] 3
    $arrow[0] = New-Object System.Drawing.PointF([float]($size * 0.33), [float]($size * 0.45))
    $arrow[1] = New-Object System.Drawing.PointF($cx, [float]($size * 0.62))
    $arrow[2] = New-Object System.Drawing.PointF([float]($size * 0.67), [float]($size * 0.45))
    $g.DrawLines($pen, $arrow)

    # Bottom bar
    $g.DrawLine($pen, [float]($size * 0.27), [float]($size * 0.74), [float]($size * 0.73), [float]($size * 0.74))

    $ms = New-Object System.IO.MemoryStream
    $bmp.Save($ms, [System.Drawing.Imaging.ImageFormat]::Png)
    $bytes = $ms.ToArray()

    $ms.Dispose()
    $pen.Dispose()
    $grad.Dispose()
    $path.Dispose()
    $g.Dispose()
    $bmp.Dispose()
    return $bytes
}

$sizes = @(16, 32, 48, 256)
$images = @()
foreach ($s in $sizes) {
    $images += ,@($s, (New-IconPng $s))
}

$fs = [System.IO.File]::Create($icoPath)
$bw = New-Object System.IO.BinaryWriter($fs)
$bw.Write([uint16]0)
$bw.Write([uint16]1)
$bw.Write([uint16]$images.Count)

$offset = 6 + 16 * $images.Count
foreach ($img in $images) {
    $s = [int]$img[0]
    $data = [byte[]]$img[1]
    $w = if ($s -ge 256) { [byte]0 } else { [byte]$s }
    $bw.Write($w)
    $bw.Write($w)
    $bw.Write([byte]0)
    $bw.Write([byte]0)
    $bw.Write([uint16]1)
    $bw.Write([uint16]32)
    $bw.Write([uint32]$data.Length)
    $bw.Write([uint32]$offset)
    $offset += $data.Length
}
foreach ($img in $images) {
    $data = [byte[]]$img[1]
    $bw.Write($data)
}
$bw.Flush()
$bw.Dispose()
$fs.Dispose()
Write-Host "Icon generated: $icoPath"
