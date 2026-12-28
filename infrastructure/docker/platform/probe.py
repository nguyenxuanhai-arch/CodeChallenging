"""Kiểm tra ACL với hai kết nối AMQP thật, không dùng quyền quản trị."""
from contextlib import closing
from secrets import token_hex

import pika


def connect(cfg, account):
    return pika.BlockingConnection(pika.ConnectionParameters(
        host=cfg['RABBITMQ_HOST'], port=int(cfg['RABBITMQ_AMQP_PORT']),
        virtual_host=cfg['RABBITMQ_VHOST'],
        credentials=pika.PlainCredentials(cfg[account + '_USERNAME'], cfg[account + '_PASSWORD']),
        blocked_connection_timeout=10, socket_timeout=5))


def denied(connection, operation, label):
    channel = connection.channel()
    try:
        operation(channel)
    except pika.exceptions.ChannelClosedByBroker as error:
        if error.reply_code != 403:
            raise
        print('OK AMQP 403', label)
    else:
        raise RuntimeError('Unexpected permission: ' + label)


def check_amqp(cfg):
    exchange = cfg['RABBITMQ_SUBMISSION_EXCHANGE']
    queue = cfg['RABBITMQ_JUDGING_QUEUE']
    routing_key = cfg['RABBITMQ_DIAGNOSTIC_ROUTING_KEY']
    with closing(connect(cfg, 'RABBITMQ_SUBMISSION_PUBLISHER')) as producer, \
            closing(connect(cfg, 'RABBITMQ_JUDGING_CONSUMER')) as consumer:
        import json
        from pathlib import Path
        import uuid
        fixture = Path(__file__).resolve().parents[3] / 'backend/contracts/fixtures/events-v1.json'
        event = json.loads(fixture.read_text(encoding='utf-8'))[0]
        event['eventId'] = str(uuid.uuid4())
        message = json.dumps(event).encode()
        headers = {'traceparent': f'00-{token_hex(16)}-{token_hex(8)}-01', 'x-request-id': str(uuid.uuid4())}
        props = pika.BasicProperties(headers=headers, content_type='application/json')
        publisher = producer.channel()
        publisher.confirm_delivery()
        publisher.basic_publish(exchange, routing_key, message, properties=props, mandatory=True)
        reader = consumer.channel()
        for _ in range(100):
            method, received, payload = reader.basic_get(queue, auto_ack=False)
            if not method:
                raise RuntimeError('Missing probe message')
            if payload != message:
                reader.basic_nack(method.delivery_tag, requeue=True)
                raise RuntimeError('Diagnostic queue not isolated')
            if received.headers != headers:
                raise RuntimeError('Tracing headers lost')
            if not method.redelivered:
                reader.basic_nack(method.delivery_tag, requeue=True)
                continue
            reader.basic_ack(method.delivery_tag)
            break
        else:
            raise RuntimeError('Probe mismatch')
        print('OK AMQP publisher confirm, trace headers, redelivery, ack')

        def publish(channel):
            channel.confirm_delivery()
            channel.basic_publish(exchange, routing_key, message, mandatory=True)

        denied(producer, lambda ch: ch.basic_get(queue), 'Submission read')
        denied(consumer, publish, 'Judging write')
        for connection in (producer, consumer):
            denied(connection, lambda ch: ch.queue_declare(queue, durable=True), 'configure')
