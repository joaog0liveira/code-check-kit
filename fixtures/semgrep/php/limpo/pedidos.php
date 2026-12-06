<?php
function buscar($db, $id) {
    $db->prepare("select * from pedido where id = ?");
    $db->query("select id, total " . "from pedido");
    $db->query('select * from pedido where preco = "$id"');
    DB::select("select * from pedido where id = ?", [$id]);
    $cache->query("item " . $id);
}

function entrar($usuario) {
    error_log("entrada de " . $usuario);
    Log::info("senha alterada");
}
