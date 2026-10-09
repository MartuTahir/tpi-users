# Correo secundario de respaldo y entrar con Google

El correo de la cuenta sigue siendo el institucional. El secundario es un respaldo: no sirve para entrar ni para buscar la cuenta. Se puede tener o no. Quitar el secundario no toca otra cosa de la cuenta.

## Guardar el correo

La persona escribe un correo personal. Si es el de la cuenta, un dominio institucional o un subdominio de esos, o si otra cuenta activa ya lo tiene como secundario, el pedido se rechaza y no sale ningún mail.

Si ese correo ya está guardado y verificado, no se envía nada.

Si es el mismo correo ya guardado pero todavía sin verificar, se reenvía el enlace de verificación. No se pide otro código.

Si es un correo nuevo, primero llega un código al institucional. El mensaje dice que alguien intenta agregar esa dirección y que, si es la persona, use el código. Recién con el código correcto se guarda el correo, todavía sin verificar, y sale un enlace al buzón nuevo. El enlace abre la página del secundario. Abrirla no confirma: hay que hacer clic. Un enlace vencido, ya usado o que no existe no marca el correo como verificado.

Mientras el correo está pendiente se puede pedir otro enlace. El anterior deja de servir. Si ya está verificado, o si no hay ninguno guardado, no se reenvía.

Quitar el secundario borra la dirección y la verificación. No manda mail. El código, el pedido pendiente y el enlace dejan de servir. Un código que se confirma después de quitar no vuelve a guardar nada.

## Código de acceso

El primer código del inicio de sesión sale siempre al institucional. Si hay un secundario verificado, se puede pedir el siguiente código ahí, o volver a pedirlo al institucional. La respuesta nombra el buzón al que salió. Pedir de nuevo el mismo buzón vuelve a mandar a ese buzón: no salta al otro.

Si se pide el secundario y no hay uno verificado, no se envía nada.

El código del secundario y el código del inicio de sesión no se pisan. Pedir uno no anula el otro.

## Restablecer la contraseña

El pedido habitual sigue igual: responde lo mismo exista o no la cuenta, y el enlace sale al institucional.

También se puede pedir el enlace al secundario, escribiendo el correo institucional. Si hay un secundario verificado, el enlace sale solo ahí y la respuesta dice que se envió, nombrando el buzón. Ese envío invalida un enlace institucional que todavía no se usó.

Si no hay secundario verificado, o la cuenta no existe, no se manda nada y la respuesta dice que no hay alternativo. Es la misma respuesta en los dos casos. Escribir el correo personal, en cualquiera de los dos pedidos, no encuentra la cuenta.

## Entrar con Google

Google entra a una cuenta que ya existe. No crea cuentas, no reemplaza al correo institucional y no sirve para buscar la cuenta: la cuenta se reconoce por el identificador que Google le asigna a la persona (el `sub`), nunca por el texto del correo, que puede cambiar.

Para poder entrar con Google hay que vincularlo una vez, desde el perfil, con la sesión iniciada con el correo institucional y la contraseña.

### Vincular Google

La persona elige su cuenta de Google. El sistema comprueba que lo que llegó es auténtico (firma de Google, que no esté vencido, que sea para esta aplicación y que Google dé el correo por verificado). Un correo escrito a mano no alcanza.

Después se aplican estas reglas, en orden. Si una falla no se manda ningún código y no se guarda nada:

1. La cuenta puede entrar. Una cuenta pendiente de activar no vincula.
2. La cuenta no tiene ya un Google vinculado.
3. Esa cuenta de Google no está en otra cuenta activa.
4. El correo de Google no es institucional ni de un subdominio institucional, y no es el secundario (verificado o no) de otra cuenta.
5. Si ya hay otro correo secundario, se avisa que va a ser reemplazado y la persona tiene que aceptarlo. Si no acepta, no cambia nada.

Si todo está bien, llega un código de 6 dígitos al correo institucional. El mensaje dice qué cuenta de Google se quiere vincular y que, si es la persona, use el código. Recién cuando el código es correcto queda guardado el vínculo; hasta entonces no hay nada guardado en la cuenta. Un código incorrecto o vencido no guarda nada.

Al confirmar, el correo de Google pasa a ser el secundario, ya verificado. Si había otro secundario, se suelta. No se manda ningún enlace de verificación a ese Gmail porque Google ya demostró que el buzón es de esa persona. Si el secundario ya era ese mismo Gmail, no se duplica, pero el código institucional se pide igual.

Este código no pisa al código de inicio de sesión ni al del secundario, y al revés.

### Entrar

Con **Continuar con Google**, desde cualquier computadora, el sistema busca la cuenta activa que tenga ese Google vinculado.

- Si no hay ninguna, no entra, no se crea una cuenta y no se dice de quién es el correo: se pide entrar con el institucional y vincular desde el perfil. Pasa lo mismo si ese Gmail es el secundario de alguien: el secundario no sirve para entrar.
- Si la cuenta todavía no activó el correo institucional, responde lo mismo que el inicio de sesión con contraseña y no hay sesión.
- Si puede entrar, se abre la misma sesión que después de un código correcto: mismas cookies y mismo historial de accesos. **No se manda ningún código** a ningún buzón.

Hay un límite de intentos por cuenta de Google, para que no sirva para probar tokens sin parar.

Si Google informa otro correo para la misma cuenta, el ingreso sigue siendo válido y el secundario se actualiza al correo nuevo, verificado. Si el correo nuevo es institucional o ya lo tiene otra cuenta, no se entra y el vínculo no se borra: hay que desvincular y volver a vincular cuando el correo sirva.

### Desvincular

Desde la sesión institucional se puede sacar el Google. Eso solo quita la forma de entrar: el Gmail sigue como secundario verificado, hasta que la persona lo quite o lo cambie. Después de desvincular, **Continuar con Google** con esa cuenta vuelve a decir que no está vinculada.

## El secundario mientras Google está vinculado

Se puede tener solo Google, solo el secundario, los dos o ninguno. Cuando están los dos son el mismo correo, y quitar uno no borra el otro.

- **Quitar el secundario** no desvincula Google: la persona sigue pudiendo entrar con Google y el secundario queda vacío.
- **Cargar otro correo** (distinto del de Google) desvincula Google, y antes hay que aceptarlo. El aviso aparece después de escribir el correo y también si el secundario estaba vacío. Con el código correcto, Google queda sin vincular y el correo nuevo queda pendiente de verificar con su enlace de siempre. Si el código es incorrecto, Google sigue vinculado.
- **Volver a poner el mismo Gmail de Google** no desvincula Google y no pide el enlace de verificación: con el código institucional queda verificado.
- Cargar un correo, aunque sea un Gmail, nunca vincula Google por sí solo.
