function Read-DeepSourceCloudRunEndpoints {
    [CmdletBinding()]
    param(
        [Parameter(Mandatory)][string]$Path,
        [Parameter(Mandatory)][string]$FirebaseProjectId,
        [Parameter(Mandatory)][string]$HostingProjectId
    )

    $routes = Get-Content -LiteralPath $Path -Raw -ErrorAction Stop |
        ConvertFrom-Json -AsHashtable -NoEnumerate -ErrorAction Stop
    $idPattern = '\A[a-z][a-z0-9-]{4,28}[a-z0-9]\z'
    if ($FirebaseProjectId -cnotmatch $idPattern -or $HostingProjectId -cnotmatch $idPattern -or
        $HostingProjectId -ceq $FirebaseProjectId -or $HostingProjectId.StartsWith('demo-') -or
        $FirebaseProjectId.StartsWith('demo-') -or $routes -isnot [System.Collections.IDictionary] -or $routes.Count -ne 5 -or
        $routes['firebase_project_id'] -isnot [string] -or $routes['hosting_project_id'] -isnot [string] -or
        $routes['firebase_project_id'] -cne $FirebaseProjectId -or $routes['hosting_project_id'] -cne $HostingProjectId -or
        $routes['hosting_project_number'] -isnot [string] -or $routes['hosting_project_number'] -cnotmatch '\A[1-9][0-9]{0,19}\z') {
        throw 'La lista autorizada requiere proyectos Firebase y de alojamiento distintos y el número del proyecto de alojamiento.'
    }
    foreach ($service in 'projects', 'tasks') {
        $url = $routes["${service}_base_url"]
        $expected = "https://deepsource-$service-$($routes['hosting_project_number']).southamerica-west1.run.app/"
        if ($url -isnot [string] -or $url -cne $expected) {
            throw "La lista autorizada requiere la URL HTTPS determinista de Cloud Run para $service."
        }
    }
    return $routes
}

Export-ModuleMember -Function Read-DeepSourceCloudRunEndpoints
