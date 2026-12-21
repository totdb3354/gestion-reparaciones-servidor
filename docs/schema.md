# Esquema de la base de datos

Fuente de verdad: `sql/crear_bd.sql` (y las migraciones de `sql/` para entornos existentes).
Tablas (generado con grep el 2026-09-14):

- `Componente`
- `Tecnico` (1.15.0: `PAPEL_ESTADISTICA` —`REPARACION`, `CRISTAL`, `POSVENTA`, `APOYO` o `NO_CUENTA`—, cómo cuenta en Estadísticas › Rendimiento; sustituye a `ES_ESTADISTICA`, que se queda sin uso para poder volver atrás; ver `sql/migracion-estadisticas-base.sql`)
- `Cliente`
- `Telefono`
- `Usuario` (1.4.0: `NOMBRE` —nombre visible—, `ACTIVO` —puede entrar— y `VERSION_ROLES` —sube con cada cambio de roles y cierra las sesiones con los de antes—; `ROL`, el rol único de antes, se mantiene al día solo para poder volver a la 1.3.1 y se quitará en una 1.3.x; `COLOR` VARCHAR(20) NULL —color de la cuenta, NULL = azul; spec 2026-12-18-color-cuenta, ver `sql/migracion-color-cuenta.sql`)
- `Horario_Periodo` (1.11.0: periodos de horario de cada técnico —`ID_TEC`, `DESDE`, `TALLER`—, únicos por técnico y fecha; el «hasta» se deduce del siguiente; ver `sql/migracion-horario-tecnico.sql`)
- `Horario_Dia` (1.11.0: días de un periodo propio, 1 = lunes … 7 = domingo, con `ENTRADA` y `SALIDA`; se borran con su periodo)
- `Usuario_Rol` (1.4.0: los roles marcados de cada usuario —`TECNICO`, `LOGISTICA`, `ADMIN`—, que se suman; ADMIN incluye LOGISTICA en el servidor, no en la tabla; ver `sql/migracion-roles-acumulables.sql`)
- `Revision`
- `Envio`
- `Envio_Telefono`
- `Reparacion`
  - `PANTALLA_ROTA` (`GLASS`/`ABRIR`, NULL) y `PANTALLA_ROTA_TEC` (FK `Tecnico`, NULL): solo en filas `AG…`. La marca «Pantalla
    rota» del formulario de glass y a quién se carga (`GLASS` → `ID_TEC`; `ABRIR` → `ENTREGADO_POR`), fijado al guardar
    (spec raíz 2026-12-21-captura-taller; `sql/migracion-captura-taller.sql`).
- `Reparacion_borrador`
- `Proveedor`
- `Lote`
- `TipoCambio`
- `Dificultad_puntos` (valores de puntos por clave, editables por el admin; 1.15.0: `PUNTOS` pasa a `DECIMAL(5,3)` con la valoración v7 y entran las claves `laser`, `revision`, `puerto_carga`, `face_id`, `digitalizador` y las de combinación `comb_segunda`, `comb_bateria_chasis`, `comb_tope_otro`, `comb_tope_telefono` y `union_dias`)
- `Calendario_festivo` (festivos por fecha; los usan Pedidos y, desde la 1.15.0, las Estadísticas: un cierre en festivo es hora extra)
- `Parametro`
- `Bloque_compra` (0.9.9: cabecera de pedido a un proveedor; `Compra_componente.ID_BLOQUE` y, desde la 0.9.15, `Compra_otro.ID_BLOQUE` apuntan a ella)
- `Proveedor_tipo` (0.9.9: tipos de pieza que vende cada proveedor, por prefijo de la referencia; la usa la previsión por proveedor de «Nuevo pedido»)
- `Proveedor_tipo_excluido` (0.9.9: modelos de cada tipo que el proveedor no vende; sin filas = todos los modelos)
- `Compra_componente`
- `Compra_otro` (0.9.15: `ID_BLOQUE`, el bloque de su proveedor, como una pieza)
- `Reparacion_componente`
- `Solicitud_Stock`
- `Log_Actividad`
- `Movimiento_telefono`
- `Modelo_equivalencia`
- `Color_equivalencia`
- `Nsys_importacion` (0.9.17: un registro por fichero de NSYS procesado —Items, histórico o maestro—; alimenta el aviso de datos antiguos)
- `Nsys_movil` (0.9.17: la foto actual de NSYS, una fila por IMEI/SN y lote; desde la 0.9.22, con el coste de NSYS de cada lote —`COSTE`, solo para la plantilla de color—; sin precios de venta)
- `Nsys_evento` (0.9.17: historial de cambios de NSYS para el rastro del teléfono; solo se añade)
- `Nsys_producto` (0.9.17: el maestro de productos, «Goods + Grade» → modelo, color y SKU; desde la 0.9.22, con el «Product Name» tal cual —`NOMBRE`— para saber cómo se llama cada color en inglés)
- `Pedido_fila` (Pedidos como la hoja: una fila por unidad pedida, de la lectura de ShippyPro o del historico de la hoja; `CERRADA_EN` NULL = pendiente (cuando dejo de estar pendiente); `ENVIO_FECHA`, `TRANSPORTISTA` y `SEGUIMIENTO` los pone la lectura de ShippyPro cuando el pedido figura como enviado, NULL = sin envio conocido; `ENVIO_ID` (id del envio en ShippyPro, no sale por la API) e `IMPRESA_EN` (cuando ShippyPro dio la etiqueta por impresa, hora de Madrid; NULL = sin imprimir) los rellena la misma lectura, que sigue mirando los envios de los ultimos 10 dias para las filas ya enviadas sin imprimir; `REABIERTA_EN` (interna, no sale por la API) es cuando el pedido volvio a estar pendiente, para no marcar la fila con un envio anterior; unica por canal, pedido y posicion; ver `sql/migracion-pedidos-tabla.sql`; en preprod, `sql/preprod-pedidos-envio.sql` y `sql/preprod-pedidos-etiqueta.sql`)
- `Pedido_fila_cambio` (cada cambio de IMEI de una fila, con quien y cuando; se borra con su fila; indices por `IMEI_ANTERIOR` e `IMEI_NUEVO` para las busquedas del bot)
- `Bot_movimiento` (lo que el bot de stock de NSYS informa que ha movido, por vuelta —`RUN_ID`—, IMEI y acción `DESCONTADO` o `DEVUELTO`, con su resultado, origen y destino de NSYS, motivo, la fecha del bot y cuándo lo guardó el ERP; única por vuelta, IMEI y acción; solo se añade; ver `sql/migracion-bot-movimiento.sql`). `Pedido_fila_cambio` tiene tres tipos de apunte nuevos del bot: `DEVUELTO`, `NO_DEVUELTO` y `SIN_DESTINO`
- `Pedido_lectura` (una lectura de ShippyPro con su resultado, filas y SKU desconocidos)
- `Nsys_producto` tiene ademas tres columnas de SKU de canal: `SKU_AMAZON_ESIM`, `SKU_PARTICULARES` y `SKU_BACKIPHONE` (ver `sql/migracion-pedidos-tabla.sql`)
- `Nsys_ubicacion` (0.9.17: traducción de cajas de NSYS a ubicaciones del ERP; datos, no código)
- `Taller_cambio` (0.9.21: lo del taller por encima de NSYS —color y grado— por IMEI, con su historia, quién y por qué, y su cierre automático cuando NSYS lo alcanza o lo cambia; ver `sql/migracion-sku-taller.sql`)
- `Taller_aviso` (0.9.21, pieza 2: lo que el taller avisa al guardar, editar o borrar una reparación sin cambiar el dato —color que no se deduce, grado que no se calcula, cambio deshecho o que ya no se puede deshacer—; solo se añade y lo lee el rastro; ver `sql/migracion-sku-taller.sql`; desde la 0.9.22, con quién y cuándo se dio por revisado —`REVISADO_POR`, `REVISADO_EN`—, ver `sql/migracion-plantillas-nsys.sql`)
- `Taller_hecho` (0.9.22, pieza 2: la marca «Hecho» de cada fila de «Por pasar a NSYS», una por IMEI y tarjeta —COLOR, GRADO o ALTA—, con quién y cuándo; la importación la borra cuando NSYS lo tiene o la marca como vuelta —`VOLVIO`— si NSYS sigue igual; ver `sql/migracion-plantillas-nsys.sql`)
