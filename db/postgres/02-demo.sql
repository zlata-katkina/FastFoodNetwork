INSERT INTO suppliers VALUES(1,'Фермерские продукты'),(2,'Городской поставщик');
INSERT INTO products VALUES(1,'Картофель'),(2,'Томаты'),(3,'Куриное филе');
INSERT INTO stock_items(id,threshold) VALUES(1,3),(2,2),(3,4);
INSERT INTO stock_batches(product_id,quantity,expiry) VALUES
(1,3,(now() AT TIME ZONE 'Europe/Moscow')::date + 2),
(1,4,(now() AT TIME ZONE 'Europe/Moscow')::date + 5),
(2,1,(now() AT TIME ZONE 'Europe/Moscow')::date - 1),
(2,6,(now() AT TIME ZONE 'Europe/Moscow')::date + 3),
(3,5,(now() AT TIME ZONE 'Europe/Moscow')::date + 2);
INSERT INTO menu_items VALUES(1,'Бургер',350.00),(2,'Картофель фри',160.00),(3,'Наггетсы',275.00),(4,'Лимонад',120.00);
