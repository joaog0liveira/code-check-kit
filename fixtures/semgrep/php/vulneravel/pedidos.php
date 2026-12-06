<?php
// Defeitos propositais: usados nos testes do kit.
function buscar($db, $conexao, $id) {
    $db->query("select * from pedido where id = '" . $id . "'");
    $db->prepare("delete from pedido where id = $id");
    mysqli_query($conexao, "select * from pedido where id = {$id}");
    $consulta = "select * from pedido where id = " . $id;
    $db->exec($consulta);
    DB::select("select * from pedido where id = $id");
}

function entrar($usuario, $senha) {
    error_log("entrada de " . $usuario . " com " . $senha);
    Log::warning("token recusado: $token");
}
