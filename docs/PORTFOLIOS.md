# Carteras, posiciones y ledger

## Modelo de cartera

Cada cartera tendrá propietario, nombre, moneda base, estado, permisos y política de riesgo. Los usuarios/miembros solo accederán a las carteras autorizadas. Separación por titular es requisito, incluso en una instancia compartida.

## Libro de operaciones como fuente de verdad

El ledger será un registro de eventos inmutable o corregible mediante eventos compensatorios. No se sobrescriben operaciones históricas de forma silenciosa. Debe representar:
- aportaciones y retiradas de efectivo;
- compras y ventas, incluyendo fills parciales;
- comisiones, cánones, impuestos y otros costes;
- dividendos, intereses y distribuciones;
- splits, consolidaciones y otras acciones corporativas;
- transferencias entre efectivo e instrumentos;
- ajustes y reconciliaciones documentados.

## Posiciones y coste medio

Las posiciones se reconstruyen a partir de eventos contabilizados. El coste medio debe tener convención explícita por instrumento y cartera, incluyendo comisión de compra, divisa y ajustes por corporate actions. Diferenciar coste histórico, precio de mercado, P&L realizado y no realizado.

No asumir que el coste medio contable equivale a coste fiscal. La fiscalidad se documentará separadamente cuando se determine jurisdicción y método.

## Dinero y divisas

Usar decimales exactos para importes, cantidades y precios; nunca float binario en contabilidad. Cada movimiento conserva moneda original, tipo de cambio, timestamp y fuente. La moneda base de cartera facilita informes, pero no elimina el desglose por divisa.

## Reconciliación

Contrastar posiciones, efectivo, órdenes y fills con fuentes externas (extractos/API). Las discrepancias deben quedar visibles y bloquear nuevas operaciones sensibles hasta resolverlas. Mantener historial de ajustes y su autor/razón.

## Acceso multiusuario

AportIQ tendrá identidades individuales para cada usuario. El acceso a los datos se concede por cartera: una persona solo puede consultar o gestionar las carteras a las que haya sido autorizada. Esta restricción debe aplicarse en backend y persistencia, también ante peticiones directas, y comprobarse con pruebas de aislamiento. La tecnología de autenticación y la matriz concreta de roles/permisos se decidirán en arquitectura y diseño del modelo de dominio.
