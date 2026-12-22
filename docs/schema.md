# Esquema de la base de datos

Fuente de verdad: `sql/crear_bd.sql` (y las migraciones de `sql/` para entornos existentes).
Tablas (generado con grep el 2026-09-14):

- `Componente`
- `Tecnico` (`PAPEL_ESTADISTICA` —`TALLER` o `APOYO`, por defecto `TALLER`—: el grupo en las Estadísticas y en la carga por puntos; un solo equipo, Taller, y el apoyo aparte, sin nivel ni objetivo. Entró en la 1.15.0 con cinco valores —`REPARACION`, `CRISTAL`, `POSVENTA`, `APOYO`, `NO_CUENTA`; ver `sql/migracion-estadisticas-base.sql`— y la carga por puntos los convierte: `REPARACION` y `CRISTAL` → `TALLER`; `APOYO`, `POSVENTA` y `NO_CUENTA` → `APOYO`; ver `sql/migracion-carga-puntos.sql`. Sustituye a `ES_ESTADISTICA`, que se queda sin uso para poder volver atrás)
- `Cliente`
- `Telefono`
- `Usuario` (1.4.0: `NOMBRE` —nombre visible—, `ACTIVO` —puede entrar— y `VERSION_ROLES` —sube con cada cambio de roles y cierra las sesiones con los de antes—; `ROL`, el rol único de antes, se mantiene al día solo para poder volver a la 1.3.1 y se quitará en una 1.3.x; `COLOR` VARCHAR(20) NULL —color de la cuenta, NULL = azul; spec 2026-12-18-color-cuenta, ver `sql/migracion-color-cuenta.sql`)
- `Horario_Periodo` (1.11.0: periodos de horario de cada técnico —`ID_TEC`, `DESDE`, `TALLER`—, únicos por técnico y fecha; el «hasta» se deduce del siguiente; ver `sql/migracion-horario-tecnico.sql`)
- `Horario_Dia` (1.11.0: días de un periodo propio, 1 = lunes … 7 = domingo, con `ENTRADA` y `SALIDA`; se borran con su periodo)
- `Usuario_Rol` (1.4.0: los roles marcados de cada usuario —`TECNICO`, `LOGISTICA`, `ADMIN`—, que se suman; ADMIN incluye LOGISTICA en el servidor, no en la tabla; ver `sql/migracion-roles-acumulables.sql`. Carga por puntos: también `RENDIMIENTO`, que ADMIN incluye en el servidor; ver `sql/migracion-carga-puntos.sql`)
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
- `Dificultad_puntos` (valores de puntos por clave, editables por el admin; 1.15.0: `PUNTOS` pasa a `DECIMAL(5,3)` con la valoración v7 y entran las claves `laser`, `revision`, `puerto_carga`, `face_id`, `digitalizador` y las de combinación `comb_segunda`, `comb_bateria_chasis`, `comb_tope_otro`, `comb_tope_telefono` y `union_dias`. Carga por puntos: `PUNTOS` es el valor vigente; `PUNTOS_ERP` el último que midió el ERP, `A_MANO` si alguien lo fijó a mano —la calibración y la igualación no lo pisan; también para lo que el admin cambió desde la 1.15.0 (migración)—, `MINUTOS`, `CASOS` y `CALCULADO_AT` de la calibración mensual; ver `sql/migracion-carga-puntos.sql`)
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
- `Carga_estimacion` (carga por puntos: puntos que se esperan de una asignación por tipo —`NORMAL`, `CHASIS`, `GLASS`, `PULIDO`—, con valor vigente, del ERP, a mano, casos y fecha del cálculo de la noche)
- `Objetivo_mes` (carga por puntos: nivel y objetivo de cada técnico fijados el día 1 de cada mes —`MES` `'AAAA-MM'`, `ID_TEC`, papel, puntos y jornadas de la ventana, nivel, si usa la mediana, media y mejor del grupo, objetivo—; se borra con su técnico)
- `Ausencia` (carga por puntos: días enteros que no viene un técnico, uno por técnico y fecha, con quién y cuándo lo marcó; se borra con su técnico)
- `Igualacion_glass` (carga por puntos: la medida de cada mes —R, G, días de cada tipo y factor R/G, nulo si hubo pocos días— con la que se igualan glass, marco y láser)
- `Parametro`: claves `OBJ_PESO_MEDIA`, `OBJ_PESO_MEJOR`, `OBJ_MIN_EQUIPO` y `OBJ_MIN_OBJETIVO` (pesos y mínimos del objetivo mensual)
- `Tecnico_papel_antes` (`ID_TEC`, `PAPEL_ESTADISTICA`, `GUARDADO_AT`) y `Dificultad_puntos_antes` (`CLAVE`, `PUNTOS`): no están en `crear_bd.sql`; las deja la migración de la carga por puntos para su vuelta atrás (`sql/vuelta-atras-carga-puntos.sql`), que las renombra a `*_devuelto` al volver atrás y deja `A_MANO` a 0, `PUNTOS_ERP`/`MINUTOS`/`CASOS`/`CALCULADO_AT` vacíos, sin `CALIBRACION_MES` y sin filas en `Igualacion_glass` (así una segunda migración hace lo mismo que la primera). `sql/comprobar-carga-puntos.sql` solo lee y vale antes, después y tras la vuelta atrás
